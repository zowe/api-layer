/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SecurityUtilsTest {

    private static final String KEY_ALIAS = "localhost";
    private static final String JWT_KEY_ALIAS = "localhost";
    private static final String WRONG_PARAMETER = "wrong";
    private static final String PUBLIC_KEY_FILE = "jwt-public-key.pub";

    private HttpsConfig.HttpsConfigBuilder httpsConfigBuilder;

    @BeforeEach
    void setUp() {
        httpsConfigBuilder = SecurityTestUtils.correctHttpsSettings();
    }

    @Nested
    class whenLoadingKey {
        @Test
        void givenValidSetup_thenReturnValidKey() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(JWT_KEY_ALIAS).build();
            Key secretKey = SecurityUtils.loadKey(httpsConfig);
            assertNotNull(secretKey);
        }

        @Test
        void givenWrongKeystore_thenReturnNull() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyStore(null).build();
            Key secretKey = SecurityUtils.loadKey(httpsConfig);
            assertNull(secretKey);
        }

        @Test
        void givenIncorrectPassword_thenThrowException() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(JWT_KEY_ALIAS).keyPassword(WRONG_PARAMETER.toCharArray()).build();
            assertThrows(HttpsConfigError.class, () -> SecurityUtils.loadKey(httpsConfig));
        }

        @Test
        void givenNullAsKeyAlias_thenThrowException() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(null).build();
            assertThrows(HttpsConfigError.class, () -> SecurityUtils.loadKey(httpsConfig));
        }
    }

    @Test
    void testLoadPublicKey() {
        HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(JWT_KEY_ALIAS).build();
        PublicKey publicKey = SecurityUtils.loadPublicKey(httpsConfig);
        assertNotNull(publicKey);
    }

    @Test
    void testLoadPublicKeyWithBadKeyStore() {
        HttpsConfig httpsConfig = httpsConfigBuilder.keyStore("/localhost.truststore.p12").build();
        assertThrows(HttpsConfigError.class, () -> SecurityUtils.loadPublicKey(httpsConfig));
    }

    @Nested
    class WhenLoadingSigningKeys {
        private static final String CA_ALIAS = "service-ca";

        @TempDir
        Path tempDir;

        @Test
        void givenNoAliases_thenPublicKeysOfPrivateKeyEntriesAreLoaded() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(KEY_ALIAS).build();

            List<PublicKey> keys = SecurityUtils.loadSigningKeys(httpsConfig, List.of());

            assertEquals(List.of(SecurityUtils.loadPublicKey(httpsConfig)), keys);
        }

        @Test
        void givenAliasOfTrustedCertificate_thenItsPublicKeyIsLoaded() throws Exception {
            HttpsConfig httpsConfig = httpsConfigBuilder.build();
            Certificate caCertificate = SecurityUtils.loadKeyStore(httpsConfig).getCertificate(CA_ALIAS);

            List<PublicKey> keys = SecurityUtils.loadSigningKeys(httpsConfig, List.of(CA_ALIAS));

            assertEquals(List.of(caCertificate.getPublicKey()), keys);
        }

        @Test
        void givenUnknownAlias_thenItIsSkipped() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(KEY_ALIAS).build();

            List<PublicKey> keys = SecurityUtils.loadSigningKeys(httpsConfig, List.of(KEY_ALIAS, WRONG_PARAMETER));

            assertEquals(List.of(SecurityUtils.loadPublicKey(httpsConfig)), keys);
        }

        @Test
        void givenSecretKeyEntryWithoutCertificate_thenItIsSkipped() throws Exception {
            char[] password = "password".toCharArray();
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(null, password);
            keyStore.setEntry("secret", new KeyStore.SecretKeyEntry(new SecretKeySpec(new byte[16], "AES")), new KeyStore.PasswordProtection(password));
            Path keyStoreFile = tempDir.resolve("secret.p12");
            try (OutputStream out = Files.newOutputStream(keyStoreFile)) {
                keyStore.store(out, password);
            }
            HttpsConfig httpsConfig = HttpsConfig.builder()
                .keyStore(keyStoreFile.toString())
                .keyStoreType("PKCS12")
                .keyStorePassword(password)
                .build();

            assertTrue(SecurityUtils.loadSigningKeys(httpsConfig, List.of()).isEmpty());
        }

        @Test
        void givenNoKeystore_thenNoKeysAreLoaded() {
            HttpsConfig httpsConfig = httpsConfigBuilder.keyStore(null).build();

            assertTrue(SecurityUtils.loadSigningKeys(httpsConfig, List.of()).isEmpty());
        }
    }

    @Test
    void testFindPrivateKeyByPublic() {
        HttpsConfig httpsConfig = httpsConfigBuilder.build();
        byte[] publicKey = loadPublicKeyFromFile();
        Key secretKey = SecurityUtils.findPrivateKeyByPublic(httpsConfig, publicKey);
        assertNotNull(secretKey);
    }

    @Test
    void testFindPrivateKeyByPublicWithIncorrectKeyPassword() {
        HttpsConfig httpsConfig = httpsConfigBuilder.keyPassword(WRONG_PARAMETER.toCharArray()).build();
        byte[] publicKey = loadPublicKeyFromFile();
        assertThrows(HttpsConfigError.class, () -> SecurityUtils.findPrivateKeyByPublic(httpsConfig, publicKey));
    }

    @Test
    void testLoadKeyStore() throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        HttpsConfig httpsConfig = httpsConfigBuilder.build();
        KeyStore keyStore = SecurityUtils.loadKeyStore(httpsConfig);
        assertTrue(keyStore.size() > 0);
    }

    @Test
    void testGenerateKeyPair() {
        KeyPair keyPair = SecurityUtils.generateKeyPair("RSA", 2048);
        assertNotNull(keyPair);
    }

    private byte[] loadPublicKeyFromFile() {
        byte[] publicKey = null;
        try {
            String keyInBase64 = new String(Files.readAllBytes(Paths.get(ClassLoader.getSystemResource(PUBLIC_KEY_FILE).toURI())));
            keyInBase64 = keyInBase64.replace("\n", "").replace("\r", "");
            publicKey = Base64.getDecoder().decode(keyInBase64);
        } catch (IOException | URISyntaxException e) {
            fail("Error reading secret key from file " + PUBLIC_KEY_FILE + ": " + e.getMessage());
        }
        return publicKey;
    }

    @Test
    void loadCertificateChainNoKeystore() throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        HttpsConfig httpsConfig = HttpsConfig.builder().build();
        Certificate[] certificates = SecurityUtils.loadCertificateChain(httpsConfig);
        assertEquals(0, certificates.length);
    }

    @Test
    void loadCertificateChain() throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(KEY_ALIAS).build();
        Certificate[] certificates = SecurityUtils.loadCertificateChain(httpsConfig);
        assertTrue(certificates.length > 0);
    }

    @Test
    void loadCertificateChainBase64() throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        HttpsConfig httpsConfig = httpsConfigBuilder.keyAlias(KEY_ALIAS).build();
        Set<String> certificatesBase64 = SecurityUtils.loadCertificateChainBase64(httpsConfig);
        assertFalse(certificatesBase64.isEmpty());
    }

    @Nested
    class GivenKeyringUrl {
        @Test
        void thenThrowException() {
            assertThrows(MalformedURLException.class, () -> SecurityUtils.keyRingUrl("safkeyring:////userId/keyRing"));
        }

        @Test
        void givenWrongFormat_thenThrowException() {
            assertThrows(MalformedURLException.class, () -> SecurityUtils.keyRingUrl("safkeyring:/userId/keyRing"));
        }
    }

    @Nested
    class WhenKeyringUrl {

        @CsvSource({
            ",false",
            "safkeyring://userid/ringid,true",
            "safkeyring:////userid/ring/id,false",
            "safkeyring:////userid//ringid,false",
            "safkeyring://///userid//ringid,false",
            "safkeyring:////id,false",
            "safkeyringjce:////userid/ringid,true",
            "keystore.p12,false"
        })
        @ParameterizedTest(name = "isKeyring({0}) should return {1}")
        void isKeyringReturnsTrueIfItIsValid(String url, boolean validity) {
            assertEquals(validity, SecurityUtils.isKeyring(url));
        }

        @CsvSource({
            ",",
            "safkeyring://userid/ringid,safkeyring://userid/ringid",
            "safkeyring:////userid/ring/id,safkeyring:////userid/ring/id",
            "safkeyring:////userid//ringid,safkeyring:////userid//ringid",
            "safkeyring:////id,safkeyring:////id",
            "safkeyringjce:////userid/ringid,safkeyringjce://userid/ringid",
            "keystore.p12,keystore.p12"
        })
        @ParameterizedTest(name = "formatKeyringUrl({0}) should return {1}")
        void formatKeyringUrlFixTheFormatIfPossible(String input, String expectedOutput) {
            assertEquals(expectedOutput, SecurityUtils.formatKeyringUrl(input));
        }

    }

    @Nested
    class WhenEncodingPem {

        private final String nl = System.lineSeparator();

        @Test
        void givenEmptyInput_thenOnlyHeaderAndFooter() {
            assertEquals("-----BEGIN PUBLIC KEY-----" + nl + "-----END PUBLIC KEY-----" + nl,
                SecurityUtils.toPem("PUBLIC KEY", new byte[0]));
        }

        @Test
        void givenShortInput_thenSingleBodyLine() {
            assertEquals("-----BEGIN CERTIFICATE-----" + nl + "AQID" + nl + "-----END CERTIFICATE-----" + nl,
                SecurityUtils.toPem("CERTIFICATE", new byte[] {1, 2, 3}));
        }

        @Test
        void givenInputOfExactlyOneLine_thenNoEmptyLine() {
            // 48 bytes = 64 Base64 characters
            String pem = SecurityUtils.toPem("X", new byte[48]);
            String[] lines = pem.split(nl);
            assertEquals(3, lines.length);
            assertEquals(64, lines[1].length());
        }

        @Test
        void givenPublicKey_thenBodyIsBase64InLinesOf64AndDecodesBack() {
            KeyPair keyPair = SecurityUtils.generateKeyPair("RSA", 2048);
            byte[] der = keyPair.getPublic().getEncoded();

            String pem = SecurityUtils.toPem("PUBLIC KEY", der);

            String[] lines = pem.split(nl);
            assertEquals("-----BEGIN PUBLIC KEY-----", lines[0]);
            assertEquals("-----END PUBLIC KEY-----", lines[lines.length - 1]);
            assertTrue(pem.endsWith(nl));
            StringBuilder body = new StringBuilder();
            for (int i = 1; i < lines.length - 1; i++) {
                assertTrue(lines[i].length() <= 64);
                if (i < lines.length - 2) {
                    assertEquals(64, lines[i].length());
                }
                body.append(lines[i]);
            }
            assertArrayEquals(der, Base64.getDecoder().decode(body.toString()));
        }

        @Test
        void givenNullType_thenNullPointerExceptionNamingTheType() {
            byte[] der = new byte[] {1, 2, 3};

            NullPointerException exception = assertThrows(NullPointerException.class, () -> SecurityUtils.toPem(null, der));

            assertTrue(exception.getMessage().contains("type"));
        }

        @Test
        void givenNullDer_thenNullPointerExceptionNamingTheDer() {
            NullPointerException exception = assertThrows(NullPointerException.class, () -> SecurityUtils.toPem("PUBLIC KEY", null));

            assertTrue(exception.getMessage().contains("DER"));
        }

    }

}
