package org.apache.guacamole.vault;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;

/**
 * Opens HTTP(S) connections to the vault broker, optionally skipping TLS verification.
 */
final class VaultBrokerHttpConnections {

    private static final HostnameVerifier TRUST_ALL_HOSTNAMES = (hostname, session) -> true;

    private static volatile SSLSocketFactory trustAllSocketFactory;

    private VaultBrokerHttpConnections() {
    }

    static HttpURLConnection openConnection(URL url, boolean sslVerify)
            throws IOException {

        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (!sslVerify && connection instanceof HttpsURLConnection)
            configureInsecureHttps((HttpsURLConnection) connection);

        return connection;
    }

    private static void configureInsecureHttps(HttpsURLConnection connection) {
        connection.setSSLSocketFactory(trustAllSocketFactory());
        connection.setHostnameVerifier(TRUST_ALL_HOSTNAMES);
    }

    private static SSLSocketFactory trustAllSocketFactory() {
        SSLSocketFactory factory = trustAllSocketFactory;
        if (factory != null)
            return factory;

        synchronized (VaultBrokerHttpConnections.class) {
            factory = trustAllSocketFactory;
            if (factory != null)
                return factory;

            try {
                TrustManager[] trustManagers = new TrustManager[] {
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {
                        }

                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType) {
                        }

                        @Override
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
                };

                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, trustManagers, null);
                trustAllSocketFactory = sslContext.getSocketFactory();
                return trustAllSocketFactory;
            }
            catch (GeneralSecurityException e) {
                throw new IllegalStateException("Failed to initialize insecure SSL context", e);
            }
        }
    }

}
