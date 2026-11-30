package stirling.software.SPDF.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Calendar;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.examples.signature.CreateSignatureBase;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.CMSException;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.CMSTypedData;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import stirling.software.common.model.ApplicationProperties;

/** Server-owned organizational seal, applied only after the workflow verifies recipient OTP. */
@Service
public class ESignatureKmsSealService {
    private final ApplicationProperties properties;
    private final KmsSignatureService kms;

    public ESignatureKmsSealService(ApplicationProperties properties, KmsSignatureService kms) {
        this.properties = properties;
        this.kms = kms;
    }

    public void seal(Path stagedPdf) throws IOException {
        var settings = properties.getSecurity().getSigning().getWorkflowSeal();
        if (!settings.isEnabled()) return;
        if (!kms.isEnabled()
                || !StringUtils.hasText(settings.getKeyId())
                || !StringUtils.hasText(settings.getCertificateChainPath())) {
            throw new IOException("Workflow KMS seal is not configured");
        }
        Path certificatePath = Path.of(settings.getCertificateChainPath());
        if (!certificatePath.isAbsolute())
            throw new IOException("Seal certificate path must be absolute");
        Path sealed = Files.createTempFile(stagedPdf.getParent(), "kms-seal-", ".pdf");
        try {
            Certificate[] chain;
            try (InputStream input = Files.newInputStream(certificatePath)) {
                chain =
                        CertificateFactory.getInstance("X.509")
                                .generateCertificates(input)
                                .toArray(Certificate[]::new);
            }
            if (chain.length == 0) throw new IOException("Seal certificate chain is empty");
            X509Certificate leaf = (X509Certificate) chain[0];
            leaf.checkValidity();
            boolean[] usage = leaf.getKeyUsage();
            if (usage != null && !usage[0] && (usage.length < 2 || !usage[1])) {
                throw new IOException("Seal certificate does not permit signing");
            }
            var algorithm = kms.resolveAlgorithm(null);
            var signer = new RemoteCmsSigner(chain, settings.getKeyId(), algorithm);
            try (var document = Loader.loadPDF(stagedPdf.toFile());
                    var options = new SignatureOptions();
                    OutputStream output = Files.newOutputStream(sealed)) {
                PDSignature signature = new PDSignature();
                signature.setFilter(PDSignature.FILTER_ADOBE_PPKLITE);
                signature.setSubFilter(PDSignature.SUBFILTER_ETSI_CADES_DETACHED);
                signature.setName(leaf.getSubjectX500Principal().getName());
                signature.setReason("Organizational seal after recipient email verification");
                signature.setSignDate(Calendar.getInstance());
                options.setPreferredSignatureSize(32768);
                document.addSignature(signature, signer, options);
                document.saveIncremental(output);
            }
            Files.move(
                    sealed,
                    stagedPdf,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (GeneralSecurityException e) {
            throw new IOException("Workflow seal certificate is invalid", e);
        } finally {
            Files.deleteIfExists(sealed);
        }
    }

    private final class RemoteCmsSigner extends CreateSignatureBase {
        private final String keyId;
        private final KmsSignatureService.KmsSignatureAlgorithm algorithm;

        private RemoteCmsSigner(
                Certificate[] chain,
                String keyId,
                KmsSignatureService.KmsSignatureAlgorithm algorithm)
                throws GeneralSecurityException, IOException {
            super(chain);
            this.keyId = keyId;
            this.algorithm = algorithm;
        }

        @Override
        public byte[] sign(InputStream content) throws IOException {
            try {
                X509Certificate leaf = (X509Certificate) getCertificateChain()[0];
                var builder =
                        new JcaSignerInfoGeneratorBuilder(
                                new JcaDigestCalculatorProviderBuilder().build());
                builder.setSignedAttributeGenerator(createCadesSignedAttributeGenerator(leaf));
                var generator = new CMSSignedDataGenerator();
                generator.addSignerInfoGenerator(
                        builder.build(new DigestSigner(keyId, algorithm), leaf));
                generator.addCertificates(new JcaCertStore(Arrays.asList(getCertificateChain())));
                var cms = generator.generate(new StreamData(content), false);
                var verificationData =
                        new org.bouncycastle.cms.CMSSignedData(
                                generator.getGeneratedDigests(), cms.getEncoded());
                // Verify the actual CMS signed attributes and content digest before publishing
                // bytes.
                var verifier = new JcaSimpleSignerInfoVerifierBuilder().build(leaf);
                if (!verificationData
                        .getSignerInfos()
                        .getSigners()
                        .iterator()
                        .next()
                        .verify(verifier)) {
                    throw new IOException("KMS seal signature verification failed");
                }
                return cms.getEncoded();
            } catch (GeneralSecurityException | CMSException | OperatorCreationException e) {
                throw new IOException("KMS seal signature verification failed", e);
            }
        }
    }

    private record StreamData(InputStream input) implements CMSTypedData {
        @Override
        public org.bouncycastle.asn1.ASN1ObjectIdentifier getContentType() {
            return org.bouncycastle.asn1.cms.CMSObjectIdentifiers.data;
        }

        @Override
        public Object getContent() {
            return input;
        }

        @Override
        public void write(OutputStream output) throws IOException {
            input.transferTo(output);
        }
    }

    private final class DigestSigner implements ContentSigner {
        private final String keyId;
        private final KmsSignatureService.KmsSignatureAlgorithm algorithm;
        private final ByteArrayOutputStream content = new ByteArrayOutputStream();

        private DigestSigner(String keyId, KmsSignatureService.KmsSignatureAlgorithm algorithm) {
            this.keyId = keyId;
            this.algorithm = algorithm;
        }

        @Override
        public AlgorithmIdentifier getAlgorithmIdentifier() {
            return new DefaultSignatureAlgorithmIdentifierFinder()
                    .find(algorithm.getCmsAlgorithmName());
        }

        @Override
        public OutputStream getOutputStream() {
            return content;
        }

        @Override
        public byte[] getSignature() {
            try {
                byte[] digest =
                        MessageDigest.getInstance(algorithm.getDigestAlgorithm())
                                .digest(content.toByteArray());
                return kms.signDigest(
                        new KmsSignatureService.KmsSigningRequest(keyId, algorithm, digest));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("KMS seal interrupted", e);
            } catch (IOException | GeneralSecurityException e) {
                throw new IllegalStateException("KMS seal failed", e);
            }
        }
    }
}
