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

import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@UtilityClass
public class SecurityUtils {

    private ApimlLogger apimlLog = ApimlLogger.of(SecurityUtils.class, YamlMessageServiceInstance.getInstance());

    private static final Pattern KEYRING_PATTERN = Pattern.compile("^(safkeyring[^:]*):/{2,4}([^/]+)/([^/]+)$");

    private static final int PEM_LINE_LENGTH = 64;

    public boolean isKeyring(String input) {
        if (input == null) return false;
        Matcher matcher = KEYRING_PATTERN.matcher(input);
        return matcher.matches();
    }

    public String formatKeyringUrl(String input) {
        if (input == null) return null;
        Matcher matcher = KEYRING_PATTERN.matcher(input);
        if (matcher.matches()) {
            return matcher.group(1) + "://" + matcher.group(2) + "/" + matcher.group(3);
        }
        return input;
    }

    public final static String COOKIE_AUTH_NAME = "apimlAuthenticationToken";

    /**
     * Loads secret key from keystore or key ring, if keystore URL has proper format {@link #KEYRING_PATTERN}
     *
     * @param config - {@link HttpsConfig} with mandatory filled fields: keyStore, keyStoreType, keyStorePassword, keyPassword,
     *               and optional filled: keyAlias and trustStore
     * @return {@link PrivateKey} or {@link javax.crypto.SecretKey} from keystore or key ring
     */
    public static PrivateKey loadKey(HttpsConfig config) {
        if (StringUtils.isNotEmpty(config.getKeyStore())) {
            try {
                KeyStore ks = loadKeyStore(config);
                char[] keyPasswordInChars = config.getKeyPassword();
                final PrivateKey key;
                if (config.getKeyAlias() != null) {
                    key = (PrivateKey) ks.getKey(config.getKeyAlias(), keyPasswordInChars);
                } else {
                    throw new KeyStoreException("No key alias provided.");
                }
                return key;
            } catch (NoSuchAlgorithmException | KeyStoreException | CertificateException | IOException
                     | UnrecoverableKeyException e) {
                apimlLog.log("org.zowe.apiml.common.errorLoadingSecretKey", e.getMessage());
                throw new HttpsConfigError(e.getMessage(), e,
                    HttpsConfigError.ErrorCode.HTTP_CLIENT_INITIALIZATION_FAILED, config);
            }
        }
        return null;
    }

    /**
     * Return certificate chain of certificate using to sing of HTTPS communication (certificate stored in keystore,
     * under keyAlias, both values are determinated via config)
     *
     * @param config defines path to KeyStore and key alias
     * @return chain of certificates loaded from Keystore to alias keyAlias from HttpsConfig
     * @throws CertificateException
     * @throws NoSuchAlgorithmException
     * @throws KeyStoreException
     * @throws IOException
     */
    public static Certificate[] loadCertificateChain(HttpsConfig config) throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        if (StringUtils.isNotEmpty(config.getKeyStore())) {
            KeyStore ks = loadKeyStore(config);
            return ks.getCertificateChain(config.getKeyAlias());
        }
        return new Certificate[0];
    }

    /**
     * Method load certification chain from KeyStore for KeyAlias stored in the HttpsConfig. Then it takes public keys
     * and convert them into Base64 code and return them as a Set.
     *
     * @param config defines path to KeyStore and key alias
     * @return Base64 codes of all public certificates determinated for KeyAlias in KeyStore
     * @throws CertificateException
     * @throws NoSuchAlgorithmException
     * @throws KeyStoreException
     * @throws IOException
     */
    public static Set<String> loadCertificateChainBase64(HttpsConfig config) throws CertificateException, NoSuchAlgorithmException, KeyStoreException, IOException {
        final Set<String> out = ConcurrentHashMap.newKeySet();
        for (Certificate certificate : loadCertificateChain(config)) {
            final byte[] certificateEncoded = certificate.getPublicKey().getEncoded();
            final String base64 = Base64.getEncoder().encodeToString(certificateEncoded);
            out.add(base64);
        }
        return out;
    }

    public String base64EncodePublicKey(X509Certificate cert) {
        return Base64.getEncoder().encodeToString(cert.getPublicKey().getEncoded());
    }

    /**
     * Loads public key from keystore or key ring, if keystore URL has proper format {@link #KEYRING_PATTERN}
     *
     * @param config - {@link HttpsConfig} with mandatory filled fields: keyStore, keyStoreType, keyStorePassword, keyPassword,
     *               and optional filled: keyAlias and trustStore
     * @return {@link PublicKey} from keystore or key ring
     */
    public static PublicKey loadPublicKey(HttpsConfig config) {
        if (StringUtils.isNotEmpty(config.getKeyStore())) {
            try {
                KeyStore ks = loadKeyStore(config);
                Certificate cert = null;
                if (config.getKeyAlias() != null) {
                    cert = ks.getCertificate(config.getKeyAlias());
                } else {
                    for (Enumeration<String> e = ks.aliases(); e.hasMoreElements(); ) {
                        String alias = e.nextElement();
                        cert = ks.getCertificate(alias);
                        if (cert != null) {
                            break;
                        }
                    }
                }
                if (cert != null) {
                    return cert.getPublicKey();
                }
            } catch (NoSuchAlgorithmException | KeyStoreException | CertificateException | IOException e) {
                apimlLog.log("org.zowe.apiml.common.errorLoadingPublicKey", e.getMessage());
                throw new HttpsConfigError(e.getMessage(), e,
                    HttpsConfigError.ErrorCode.HTTP_CLIENT_INITIALIZATION_FAILED, config);
            }
        }
        return null;
    }

    /**
     * Loads public keys which can be used to verify JWT tokens from keystore or keyring.
     *
     * @param config  {@link HttpsConfig} with mandatory filled fields: keyStore, keyStoreType, keyStorePassword
     * @param aliases aliases of certificates to load, if empty the certificates of all entries with a private key are
     *                loaded
     * @return list of {@link PublicKey}, aliases without a certificate are skipped
     */
    public static List<PublicKey> loadSigningKeys(HttpsConfig config, Collection<String> aliases) {
        if (StringUtils.isNotEmpty(config.getKeyStore())) {
            try {
                KeyStore ks = loadKeyStore(config);
                List<PublicKey> pubKeys = new ArrayList<>();
                for (String alias : aliases.isEmpty() ? getPrivateKeyAliases(ks) : aliases) {
                    var cert = ks.getCertificate(alias);
                    if (cert != null) {
                        pubKeys.add(cert.getPublicKey());
                    } else {
                        log.warn("There is no certificate with alias '{}' in the keystore, it is not used to verify JWT tokens", alias);
                    }
                }
                return pubKeys;
            } catch (NoSuchAlgorithmException | KeyStoreException | CertificateException | IOException e) {
                apimlLog.log("org.zowe.apiml.common.errorLoadingPublicKey", e.getMessage());
                throw new HttpsConfigError(e.getMessage(), e,
                    HttpsConfigError.ErrorCode.HTTP_CLIENT_INITIALIZATION_FAILED, config);
            }
        }
        return Collections.emptyList();
    }

    private static List<String> getPrivateKeyAliases(KeyStore ks) throws KeyStoreException {
        List<String> aliases = new ArrayList<>();
        for (Enumeration<String> e = ks.aliases(); e.hasMoreElements(); ) {
            String alias = e.nextElement();
            if (ks.isKeyEntry(alias)) {
                aliases.add(alias);
            }
        }
        return aliases;
    }

    /**
     * Finds a private key by public key in keystore or key ring, if keystore URL has proper format {@link #KEYRING_PATTERN}
     *
     * @param config    {@link HttpsConfig} with mandatory filled fields: keyStore, keyStoreType, keyStorePassword, keyPassword,
     *                  and optional filled: keyAlias and trustStore
     * @param publicKey in byte[]
     * @return {@link PrivateKey} from keystore or key ring
     */
    public static Key findPrivateKeyByPublic(HttpsConfig config, byte[] publicKey) {
        if (StringUtils.isNotEmpty(config.getKeyStore())) {
            try {
                KeyStore ks = loadKeyStore(config);
                char[] keyPasswordInChars = config.getKeyPassword();
                Key key = null;
                for (Enumeration<String> e = ks.aliases(); e.hasMoreElements(); ) {
                    String alias = e.nextElement();
                    Certificate cert = ks.getCertificate(alias);
                    if (Arrays.equals(cert.getPublicKey().getEncoded(), publicKey)) {
                        key = ks.getKey(alias, keyPasswordInChars);
                        if (key != null) {
                            break;
                        }
                    }
                }
                return key;
            } catch (NoSuchAlgorithmException | KeyStoreException | CertificateException | IOException |
                     UnrecoverableKeyException e) {
                apimlLog.log("org.zowe.apiml.common.errorLoadingSecretKey", e.getMessage());
                throw new HttpsConfigError("Error loading secret key: " + e.getMessage(), e,
                    HttpsConfigError.ErrorCode.HTTP_CLIENT_INITIALIZATION_FAILED, config);
            }
        }
        return null;
    }

    /**
     * Loads keystore or key ring, if keystore URL has proper format {@link #KEYRING_PATTERN}, from specified location
     *
     * @param type     - type of store
     * @param path     - path or URL of store
     * @param password - password to the store
     * @return the new {@link KeyStore} or key ring as {@link KeyStore}
     * @throws IOException
     * @throws CertificateException
     * @throws NoSuchAlgorithmException
     * @throws KeyStoreException
     */
    public static KeyStore loadKeyStore(String type, String path, char[] password) throws IOException, CertificateException, NoSuchAlgorithmException, KeyStoreException {
        KeyStore ks = KeyStore.getInstance(type);
        try (InputStream inputStream = SecurityUtils.isKeyring(path) ?
            new URL(path).openStream() : new FileInputStream(path)) {
            ks.load(inputStream, password);
            return ks;
        }
    }

    /**
     * Loads keystore or key ring, if keystore URL has proper format {@link #KEYRING_PATTERN}, from specified location
     *
     * @param config {@link HttpsConfig} with mandatory filled fields: keyStore, keyStoreType, keyStorePassword,
     *               and optional filled: trustStore
     * @return the new {@link KeyStore} or key ring as {@link KeyStore}
     * @throws KeyStoreException
     * @throws IOException
     * @throws CertificateException
     * @throws NoSuchAlgorithmException
     */
    public static KeyStore loadKeyStore(HttpsConfig config) throws KeyStoreException, IOException, CertificateException, NoSuchAlgorithmException {
        return loadKeyStore(config.getKeyStoreType(), config.getKeyStore(), config.getKeyStorePassword());
    }

    /**
     * Creates an {@link URL} to key ring location
     *
     * @param uri - key ring location
     * @return the new {@link URL} with 2 slashes instead of 4
     * @throws MalformedURLException throws in case of incorrect key ring format
     */
    public static URL keyRingUrl(String uri) throws MalformedURLException {
        if (!isKeyring(uri)) {
            throw new MalformedURLException("Incorrect key ring format: " + uri
                + ". Make sure you use format safkeyring://userId/keyRing");
        }
        return new URL(formatKeyringUrl(uri));
    }

    /**
     * Creates a pair of {@link PrivateKey} and {@link PublicKey} keys
     *
     * @param algorithm - key algorithm
     * @param keySize   - key size
     * @return the new {@link KeyPair}
     */
    public static KeyPair generateKeyPair(String algorithm, int keySize) {
        KeyPair kp = null;
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(algorithm);
            kpg.initialize(keySize);
            kp = kpg.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            log.debug("An error occurred while generating keypair: {}", e.getMessage());
        }
        return kp;
    }

    /**
     * Encodes DER bytes as a PEM block (RFC 7468): {@code -----BEGIN <type>-----}, the Base64 body in
     * 64-character lines, {@code -----END <type>-----}.
     * <p>
     * Every line ends with the platform line separator. That is what BouncyCastle's {@code PemWriter} did:
     * it wrote through a {@code BufferedWriter}, so each boundary and body line ended with
     * {@code Writer.newLine()}. Keeping the same separator keeps the endpoint output byte-identical with
     * the writer this replaces; on the supported platforms (Linux and z/OS UNIX System Services) the Java
     * line separator is {@code \n}, the line ending RFC 7468 specifies.
     *
     * @param type PEM label, e.g. {@code PUBLIC KEY} or {@code CERTIFICATE}; must not be null
     * @param der  the DER-encoded object; must not be null
     * @return the PEM block
     * @throws NullPointerException if {@code type} or {@code der} is null
     */
    public static String toPem(String type, byte[] der) {
        Objects.requireNonNull(type, "The PEM type must not be null.");
        Objects.requireNonNull(der, "The DER bytes must not be null.");
        String newLine = System.lineSeparator();
        String body = Base64.getEncoder().encodeToString(der);
        StringBuilder pem = new StringBuilder()
            .append("-----BEGIN ").append(type).append("-----").append(newLine);
        for (int i = 0; i < body.length(); i += PEM_LINE_LENGTH) {
            pem.append(body, i, Math.min(body.length(), i + PEM_LINE_LENGTH)).append(newLine);
        }
        return pem.append("-----END ").append(type).append("-----").append(newLine).toString();
    }

    public static char[] readPassword(Object value) {
        if (value == null) return new char[0];
        if (value instanceof char[]) {
            return (char[]) value;
        }
        if (!(value instanceof String)) {
            value = value.toString();
        }

        return ((String) value).toCharArray();
    }

}
