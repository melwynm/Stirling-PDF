package stirling.software.SPDF.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.DigestInfo;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;

import stirling.software.SPDF.model.api.esign.ESignatureSendRequest;
import stirling.software.SPDF.model.signing.SigningRecipient.Method;
import stirling.software.SPDF.service.ESignatureWorkflowService.ActorContext;
import stirling.software.common.model.ApplicationProperties;
import stirling.software.common.service.SigningNotificationProvider;
import stirling.software.common.service.SigningNotificationProvider.SigningNotificationMessage;

import tools.jackson.databind.json.JsonMapper;

class ESignatureKmsSealServiceTest {
    @TempDir Path directory;
    private ApplicationProperties properties;
    private KmsSignatureService kms;
    private ESignatureKmsSealService service;
    private Path pdf;
    private KeyPair key;
    private X509Certificate certificate;

    @BeforeEach
    void setUp() throws Exception {
        properties = new ApplicationProperties();
        kms = mock(KmsSignatureService.class);
        service = new ESignatureKmsSealService(properties, kms);
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key = generator.generateKeyPair();
        X500Name name = new X500Name("CN=Workflow Seal Test");
        var builder =
                new JcaX509v3CertificateBuilder(
                        name,
                        BigInteger.ONE,
                        Date.from(Instant.now().minusSeconds(60)),
                        Date.from(Instant.now().plusSeconds(3600)),
                        name,
                        key.getPublic());
        certificate =
                new JcaX509CertificateConverter()
                        .getCertificate(
                                builder.build(
                                        new JcaContentSignerBuilder("SHA256withRSA")
                                                .build(key.getPrivate())));
        Path chain = directory.resolve("certificate.der");
        Files.write(chain, certificate.getEncoded());
        var settings = properties.getSecurity().getSigning().getWorkflowSeal();
        settings.setEnabled(true);
        settings.setKeyId("test-key");
        settings.setCertificateChainPath(chain.toString());
        when(kms.isEnabled()).thenReturn(true);
        when(kms.resolveAlgorithm(null))
                .thenReturn(KmsSignatureService.KmsSignatureAlgorithm.SHA256_WITH_RSA);
        when(kms.signDigest(any()))
                .thenAnswer(
                        invocation -> {
                            KmsSignatureService.KmsSigningRequest request =
                                    invocation.getArgument(0);
                            assertEquals("test-key", request.keyId());
                            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                            cipher.init(Cipher.ENCRYPT_MODE, key.getPrivate());
                            return cipher.doFinal(
                                    new DigestInfo(
                                                    new AlgorithmIdentifier(
                                                            NISTObjectIdentifiers.id_sha256,
                                                            DERNull.INSTANCE),
                                                    request.digest())
                                            .getEncoded());
                        });
        pdf = directory.resolve("document.pdf");
        try (var document = new PDDocument()) {
            document.addPage(new PDPage());
            document.save(pdf.toFile());
        }
    }

    @Test
    void sealsActualPdfIncrementallyAndSupportsMultipleSeals() throws Exception {
        byte[] original = Files.readAllBytes(pdf);
        service.seal(pdf);
        service.seal(pdf);
        byte[] bytes = Files.readAllBytes(pdf);
        assertArrayEquals(original, java.util.Arrays.copyOf(bytes, original.length));
        try (var document = Loader.loadPDF(bytes)) {
            assertEquals(2, document.getSignatureDictionaries().size());
            for (var signature : document.getSignatureDictionaries()) {
                var cms =
                        new CMSSignedData(
                                new CMSProcessableByteArray(signature.getSignedContent(bytes)),
                                new java.io.ByteArrayInputStream(signature.getContents(bytes)));
                assertTrue(
                        cms.getSignerInfos()
                                .getSigners()
                                .iterator()
                                .next()
                                .verify(
                                        new JcaSimpleSignerInfoVerifierBuilder()
                                                .build(certificate)));
            }
            int[] range = document.getSignatureDictionaries().getLast().getByteRange();
            assertEquals(bytes.length, (long) range[2] + range[3]);
        }
        verify(kms, times(2)).signDigest(any());
    }

    @ParameterizedTest
    @CsvSource({"EMAIL_OTP,EMAIL_OTP", "EMAIL_OTP,EMAIL_LINK", "EMAIL_LINK,EMAIL_OTP"})
    void twoRecipientRequestIsSealedOnceOverTheFinishedDocument(Method first, Method second)
            throws Exception {
        List<SigningNotificationMessage> messages = new ArrayList<>();
        SigningNotificationProvider email =
                new SigningNotificationProvider() {
                    @Override
                    public String channel() {
                        return "email";
                    }

                    @Override
                    public void send(SigningNotificationMessage message) {
                        messages.add(message);
                    }
                };
        var workflows =
                new ESignatureWorkflowService(
                        JsonMapper.builder().build(),
                        directory.resolve("requests"),
                        new ESignaturePdfService(service),
                        null,
                        List.of(email));
        var actor = new ActorContext("Requester", "requester@example.com", "127.0.0.1", "JUnit");
        var create = ESignatureWorkflowConcurrencyTest.parallelCreateRequest();
        create.getRecipients().get(0).setAuthenticationMethod(first);
        create.getRecipients().get(1).setAuthenticationMethod(second);
        var file =
                new MockMultipartFile(
                        "file", "nda.pdf", "application/pdf", Files.readAllBytes(pdf));
        String id = workflows.createRequest(file, create, actor).getId();
        var sent = workflows.sendRequest(id, new ESignatureSendRequest(), actor);

        int step = 0;
        for (var entry :
                List.of(
                        Map.entry("first-recipient", first),
                        Map.entry("second-recipient", second))) {
            String token = ESignatureWorkflowConcurrencyTest.tokenFor(sent, entry.getKey());
            var signing = ESignatureWorkflowConcurrencyTest.signRequest(entry.getKey());
            if (entry.getValue() == Method.EMAIL_OTP) {
                workflows.issueSigningOtp(token, signing);
                Matcher code = Pattern.compile("\\b[0-9]{6}\\b").matcher(messages.getLast().body());
                assertTrue(code.find());
                signing.setOtp(code.group());
            }
            workflows.sign(token, signing, actor);
            step++;
            verify(kms, times(step == 2 ? 1 : 0)).signDigest(any());
        }

        byte[] bytes = Files.readAllBytes(workflows.getDocumentPath(id, actor));
        try (var document = Loader.loadPDF(bytes)) {
            assertEquals(1, document.getSignatureDictionaries().size());
            int[] range = document.getSignatureDictionaries().getFirst().getByteRange();
            assertEquals(bytes.length, (long) range[2] + range[3], "nothing follows the seal");
        }
    }

    @Test
    void rejectsWrongRemoteSignatureWithoutChangingPdf() throws Exception {
        doReturn(new byte[256]).when(kms).signDigest(any());
        byte[] original = Files.readAllBytes(pdf);
        assertThrows(java.io.IOException.class, () -> service.seal(pdf));
        assertArrayEquals(original, Files.readAllBytes(pdf));
    }

    @Test
    void enabledButUnconfiguredFailsClosed() throws Exception {
        when(kms.isEnabled()).thenReturn(false);
        byte[] original = Files.readAllBytes(pdf);
        assertThrows(java.io.IOException.class, () -> service.seal(pdf));
        assertArrayEquals(original, Files.readAllBytes(pdf));
        verify(kms, never()).signDigest(any());
    }

    @Test
    void disabledSealDoesNotCallProvider() throws Exception {
        properties.getSecurity().getSigning().getWorkflowSeal().setEnabled(false);
        byte[] original = Files.readAllBytes(pdf);
        service.seal(pdf);
        assertArrayEquals(original, Files.readAllBytes(pdf));
        verify(kms, never()).signDigest(any());
    }
}
