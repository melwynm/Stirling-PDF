package stirling.software.SPDF.controller.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.DigestCalculator;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.bouncycastle.tsp.TSPAlgorithms;
import org.bouncycastle.tsp.TimeStampRequest;
import org.bouncycastle.tsp.TimeStampResponseGenerator;
import org.bouncycastle.tsp.TimeStampTokenGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.sun.net.httpserver.HttpServer;

import stirling.software.SPDF.model.api.security.SignatureValidationRequest;
import stirling.software.SPDF.model.api.security.SignatureValidationResult;
import stirling.software.SPDF.model.api.security.TimestampPdfRequest;
import stirling.software.SPDF.service.CertificateValidationService;
import stirling.software.common.model.ApplicationProperties;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.TempFile;
import stirling.software.common.util.TempFileManager;

/** Runs the tool against a real RFC 3161 exchange with a timestamp server inside the test. */
class TimestampControllerTest {

    @TempDir Path tempDir;

    private HttpServer tsa;
    private String tsaUrl;
    private CustomPDFDocumentFactory factory;
    private ApplicationProperties properties;
    private TimestampController controller;

    @BeforeEach
    void setUp() throws Exception {
        TimeStampResponseGenerator responses = createTsa();
        tsa = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tsa.createContext(
                "/tsr",
                exchange -> {
                    byte[] reply;
                    try (InputStream in = exchange.getRequestBody()) {
                        TimeStampRequest request = new TimeStampRequest(in.readAllBytes());
                        reply =
                                responses
                                        .generate(request, BigInteger.ONE, new Date())
                                        .getEncoded();
                    } catch (Exception e) {
                        throw new IOException(e);
                    }
                    exchange.getResponseHeaders()
                            .add("Content-Type", "application/timestamp-reply");
                    exchange.sendResponseHeaders(200, reply.length);
                    exchange.getResponseBody().write(reply);
                    exchange.close();
                });
        tsa.start();
        tsaUrl = "http://127.0.0.1:" + tsa.getAddress().getPort() + "/tsr";

        factory = mock(CustomPDFDocumentFactory.class);
        lenient()
                .when(factory.load(any(MockMultipartFile.class), anyBoolean()))
                .thenAnswer(
                        call -> Loader.loadPDF(call.<MockMultipartFile>getArgument(0).getBytes()));
        lenient()
                .when(factory.load(any(InputStream.class)))
                .thenAnswer(
                        call -> Loader.loadPDF(call.<InputStream>getArgument(0).readAllBytes()));

        TempFileManager tempFiles = mock(TempFileManager.class);
        lenient()
                .when(tempFiles.createManagedTempFile(anyString()))
                .thenAnswer(
                        call -> {
                            TempFile file = mock(TempFile.class);
                            lenient()
                                    .when(file.getFile())
                                    .thenReturn(tempDir.resolve("out.pdf").toFile());
                            return file;
                        });
        properties = new ApplicationProperties();
        controller = new TimestampController(factory, properties, tempFiles);
    }

    @AfterEach
    void tearDown() {
        tsa.stop(0);
    }

    @Test
    void addsATimestampThatOurOwnValidatorAccepts() throws Exception {
        properties.getSecurity().getTimestamp().setCustomTsaUrls(List.of(tsaUrl));
        byte[] original = createPdf();

        byte[] stamped = timestamp(original, tsaUrl);

        // Appended as a new revision: earlier signatures would still cover the same bytes
        assertThat(Arrays.copyOf(stamped, original.length)).isEqualTo(original);
        try (PDDocument document = Loader.loadPDF(stamped)) {
            PDSignature signature = document.getSignatureDictionaries().getFirst();
            assertThat(signature.getSubFilter()).isEqualTo("ETSI.RFC3161");
        }
        SignatureValidationResult result = validate(stamped).getFirst();
        assertThat(result.getErrorMessage()).isNull();
        assertThat(result.isValid()).isTrue();
        assertThat(result.isCoversWholeDocument()).isTrue();
        assertThat(result.getValidationTimeSource()).isEqualTo("document-timestamp");
    }

    @Test
    void keepsAnEarlierTimestampValid() throws Exception {
        properties.getSecurity().getTimestamp().setCustomTsaUrls(List.of(tsaUrl));

        byte[] twice = timestamp(timestamp(createPdf(), tsaUrl), tsaUrl);

        assertThat(validate(twice))
                .hasSize(2)
                .allSatisfy(result -> assertThat(result.isValid()).isTrue());
    }

    @Test
    void usesTheConfiguredDefaultWhenNoServerIsGiven() throws Exception {
        properties.getSecurity().getTimestamp().setDefaultTsaUrl(tsaUrl);

        assertThat(validate(timestamp(createPdf(), " "))).hasSize(1);
    }

    @Test
    void matchesTheSchemeAndHostWithoutRegardToCase() throws Exception {
        properties.getSecurity().getTimestamp().setCustomTsaUrls(List.of(tsaUrl));

        assertThat(validate(timestamp(createPdf(), tsaUrl.replace("http:", "HTTP:")))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://169.254.169.254/latest/meta-data",
                "http://timestamp.digicert.com:8080",
                "http://timestamp.digicert.com/?next=http://localhost",
                "http://timestamp.digicert.com@localhost/",
                "file:///etc/passwd",
                "not a url"
            })
    void rejectsServersThatAreNotAllowed(String url) {
        assertThatThrownBy(() -> timestamp(createPdf(), url))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not in the allowed list");
    }

    @Test
    void ignoresConfiguredAddressesThatAreNotHttp() {
        properties.getSecurity().getTimestamp().setCustomTsaUrls(List.of("file:///etc/passwd", ""));

        assertThatThrownBy(() -> timestamp(createPdf(), "file:///etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void saysWhichServerDidNotAnswer() {
        properties.getSecurity().getTimestamp().setCustomTsaUrls(List.of(tsaUrl));
        tsa.stop(0);

        assertThatThrownBy(() -> timestamp(createPdf(), tsaUrl))
                .isInstanceOf(TimestampController.TimestampServerException.class)
                .hasMessageContaining(tsaUrl);
    }

    private byte[] timestamp(byte[] pdf, String url) throws Exception {
        TimestampPdfRequest request = new TimestampPdfRequest();
        request.setFileInput(pdfFile(pdf));
        request.setTsaUrl(url);
        ResponseEntity<StreamingResponseBody> response = controller.timestampPdf(request);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        return out.toByteArray();
    }

    private List<SignatureValidationResult> validate(byte[] pdf) throws Exception {
        ValidateSignatureController validator =
                new ValidateSignatureController(
                        factory,
                        new CertificateValidationService(null, new ApplicationProperties(), null));
        SignatureValidationRequest request = new SignatureValidationRequest();
        request.setFileInput(pdfFile(pdf));
        return validator.validateSignature(request).getBody();
    }

    private static MockMultipartFile pdfFile(byte[] pdf) {
        return new MockMultipartFile("fileInput", "test.pdf", "application/pdf", pdf);
    }

    private static byte[] createPdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static TimeStampResponseGenerator createTsa() throws Exception {
        KeyPair keys = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        X500Name name = new X500Name("CN=Test TSA");
        Instant now = Instant.now();
        JcaX509v3CertificateBuilder builder =
                new JcaX509v3CertificateBuilder(
                        name,
                        BigInteger.ONE,
                        Date.from(now.minusSeconds(3600)),
                        Date.from(now.plusSeconds(3600)),
                        name,
                        keys.getPublic());
        builder.addExtension(
                Extension.extendedKeyUsage,
                true,
                new ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping));
        X509Certificate certificate =
                new JcaX509CertificateConverter()
                        .getCertificate(
                                builder.build(
                                        new JcaContentSignerBuilder("SHA256withRSA")
                                                .build(keys.getPrivate())));
        DigestCalculator digest =
                new JcaDigestCalculatorProviderBuilder()
                        .build()
                        .get(new AlgorithmIdentifier(TSPAlgorithms.SHA256));
        TimeStampTokenGenerator tokens =
                new TimeStampTokenGenerator(
                        new JcaSimpleSignerInfoGeneratorBuilder()
                                .build("SHA256withRSA", keys.getPrivate(), certificate),
                        digest,
                        new ASN1ObjectIdentifier("1.2.3.4"));
        tokens.addCertificates(new JcaCertStore(List.of(certificate)));
        return new TimeStampResponseGenerator(tokens, TSPAlgorithms.ALLOWED);
    }
}
