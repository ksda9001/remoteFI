package net.norns.remotecontrol;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.net.Socket;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

final class Tls {
    private static final String ALIAS = "shared-control-host-ec";

    static final class Host {
        final SSLContext context;
        final String fingerprint;
        Host(SSLContext context, String fingerprint) {
            this.context = context;
            this.fingerprint = fingerprint;
        }
    }

    static synchronized Host host() throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if (!keys.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    // Conscrypt calls the keystore to sign an already computed TLS digest.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256).build());
            generator.generateKeyPair();
        }
        PrivateKey key = (PrivateKey) keys.getKey(ALIAS, null);
        X509Certificate cert = (X509Certificate) keys.getCertificate(ALIAS);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{new X509KeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket s) { return null; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) {
                return "EC".equals(type) ? new String[]{ALIAS} : null;
            }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket s) {
                return "EC".equals(type) ? ALIAS : null;
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{cert} : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key : null; }
        }}, null, null);
        return new Host(context, Protocol.encode(hash(cert)));
    }

    static SSLContext client(byte[] expectedPin) throws GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                throw new CertificateException("Client certificates are not used");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                try {
                    if (chain != null && chain.length > 0 && MessageDigest.isEqual(expectedPin, hash(chain[0]))) {
                        chain[0].checkValidity();
                        return;
                    }
                } catch (GeneralSecurityException failure) {
                    throw new CertificateException("Invalid host certificate", failure);
                }
                throw new CertificateException("Host certificate does not match invitation");
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        return context;
    }

    private static byte[] hash(X509Certificate cert) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
    }
}
