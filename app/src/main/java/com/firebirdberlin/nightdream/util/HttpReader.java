/*
 * NightDream
 * Copyright (C) 2025 Stefan Fruhner
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.firebirdberlin.nightdream.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

import com.firebirdberlin.nightdream.BuildConfig;
import com.firebirdberlin.nightdream.R;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

public class HttpReader {
    private static final String TAG = HttpReader.class.getSimpleName();
    private static SSLSocketFactory extendedSslSocketFactory = null;

    private final static int READ_TIMEOUT = 10000;
    private final static int CONNECT_TIMEOUT = 10000;
    private final File cacheBaseDir;
    private final Context context;
    private final long unsuccessfulAttemptTimeout = 1000 * 60 * 10; // 10 Minutes
    private long requestTimestamp;
    private long cacheExpirationTimeMillis = 1000 * 60 * 60 * 24;

    public HttpReader(Context context, final String cacheFileName) {
        this.cacheBaseDir = new File(context.getCacheDir(), cacheFileName);
        if (!this.cacheBaseDir.exists()) {
            this.cacheBaseDir.mkdirs();
        }
        this.context = context;
    }

    private File getCacheFileForUrl(String urlString) {
        // Using hashCode as a simple way to get a unique-ish filename
        // A more robust solution might use a cryptographic hash (e.g., MD5) or URL encoding.
        String uniqueFileName = String.valueOf(urlString.hashCode());
        return new File(cacheBaseDir, uniqueFileName);
    }

    private File getLockFileForUrl(String urlString) {
        String uniqueFileName = String.valueOf(urlString.hashCode());
        return new File(cacheBaseDir, uniqueFileName + ".lock~");
    }

    private static String getResponseText(InputStream inputStream) throws IOException {
        try (
                BufferedReader br = new BufferedReader(
                    new InputStreamReader(inputStream, StandardCharsets.UTF_8)
                )
        ) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        }
    }

    /**
     * Writes to a temporary file first and renames it afterwards. A reader (or a crash
     * while writing) can therefore never see a truncated cache file, and a failed write
     * keeps the previous cache.
     */
    private static void storeCacheFile(File cacheFile, String responseText) {
        File tmpFile = new File(cacheFile.getParentFile(), cacheFile.getName() + ".tmp");
        try (FileOutputStream stream = new FileOutputStream(tmpFile)) {
            stream.write(responseText.getBytes(StandardCharsets.UTF_8));
            stream.flush();
        } catch (IOException e) {
            Log.e(TAG, "could not write " + tmpFile + ": " + e.getMessage());
            tmpFile.delete();
            return;
        }
        if (tmpFile.renameTo(cacheFile)) {
            Log.i(TAG, cacheFile.toString() + " stored");
        } else {
            Log.e(TAG, "could not rename " + tmpFile + " to " + cacheFile);
            tmpFile.delete();
        }
    }

    private static String readFromCacheFile(File cacheFile) {
        try (DataInputStream in = new DataInputStream(new FileInputStream(cacheFile))) {
            byte[] bytes = new byte[(int) cacheFile.length()];
            in.readFully(bytes); // a single read() may return fewer bytes than requested
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    public static boolean hasNetworkConnection(Context context) {
        ConnectivityManager cm =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);

        NetworkCapabilities capabilities = null;
        if (cm != null) {
            capabilities = cm.getNetworkCapabilities(cm.getActiveNetwork());
        }

        if (capabilities != null) {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                return true;
            } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return true;
            } else {
                return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            }
        }
        return false;
    }

    public long getRequestTimestamp() {
        return requestTimestamp;
    }

    public void setCacheExpirationTimeMillis(long cacheExpirationTimeMillis) {
        this.cacheExpirationTimeMillis = cacheExpirationTimeMillis;
    }

    /**
     * Returns the cached response for the url even if it is older than the expiration
     * time (e.g. when the device is offline). Returns "" if there is no cache.
     * The caller has to decide whether the content is still usable.
     */
    public String readCacheIgnoringExpiry(String urlString) {
        File cacheFile = getCacheFileForUrl(urlString);
        if (!cacheFile.exists()) {
            return "";
        }
        String text = readFromCacheFile(cacheFile);
        if (text == null) {
            return "";
        }
        requestTimestamp = cacheFile.lastModified();
        Log.d(TAG, "Returning (possibly expired) cache for " + urlString);
        return text;
    }

    public String readUrl(String urlString, boolean overrideCache) {
        Log.d(TAG, "readUrl()");
        int responseCode = 0;
        String responseText = "";
        long now = System.currentTimeMillis();
        requestTimestamp = 0L;

        File currentCacheFile = getCacheFileForUrl(urlString);
        File currentLockFile = getLockFileForUrl(urlString);

        // load the data from the cache if new enough
        if (!overrideCache && currentCacheFile.exists() && currentCacheFile.lastModified() > now - cacheExpirationTimeMillis) {
            responseText = readFromCacheFile(currentCacheFile);
            requestTimestamp = currentCacheFile.lastModified();
            Log.d(TAG, "Returning from cache for " + urlString);
            return responseText;
        }

        // for unsuccessful attempts we need to block execution for a certain amount of time
        // (NOTE: the lock file is also created before successful requests, so this blocks
        // every new network request for 10 minutes, including forced refreshes)
        if (currentLockFile.exists() && currentLockFile.lastModified() > now - unsuccessfulAttemptTimeout) {
            Log.i(TAG, "Network access is locked for " + urlString);
            return responseText;
        }

        if (!hasNetworkConnection(context)) {
            Log.i(TAG, "no network connection");
            return responseText;
        }

        createLockFile(currentLockFile);

        Log.i(TAG, "requesting " + urlString);
        try {
            URL url = new URL(urlString);
            HttpURLConnection urlConnection = (HttpURLConnection) url.openConnection();
            if (urlConnection instanceof HttpsURLConnection) {
                SSLSocketFactory factory = getExtendedSslSocketFactory(context);
                if (factory != null) {
                    ((HttpsURLConnection) urlConnection).setSSLSocketFactory(factory);
                }
            }
            String userAgent = "NightDream/" + BuildConfig.VERSION_NAME
                    + " (https://github.com/firebirdberlin/NightDream; stefan.fruhner@googlemail.com)";
            Log.i(TAG, "userAgent: " + userAgent);
            urlConnection.setRequestProperty("User-Agent", userAgent);
            urlConnection.setConnectTimeout(CONNECT_TIMEOUT);
            urlConnection.setReadTimeout(READ_TIMEOUT);
            responseCode = urlConnection.getResponseCode();
            if (responseCode == 200) {
                responseText = getResponseText(urlConnection.getInputStream());
                requestTimestamp = now;
                storeCacheFile(currentCacheFile, responseText);
            }
            urlConnection.disconnect();
        } catch (SocketTimeoutException e) {
            Log.e(TAG, "Http Timeout for " + urlString);
            return responseText;
        } catch (UnknownHostException e) {
            Log.e(TAG, "Unknown host for " + urlString);
            return responseText;
        } catch (Exception e) {
            Log.e(TAG, "Network error reading URL: " + urlString, e);
        }
        Log.i(TAG, "Returning from network for " + urlString);
        Log.i(TAG, "responseCode: " + responseCode);
        // the body can be large (and logcat truncates long lines): log only its size
        Log.i(TAG, "responseText length: " + responseText.length());
        return responseText;
    }

    private static X509TrustManager findX509TrustManager(TrustManager[] managers) {
        if (managers == null) return null;
        for (TrustManager manager : managers) {
            if (manager instanceof X509TrustManager) {
                return (X509TrustManager) manager;
            }
        }
        return null;
    }

    /**
     * Makes the bundled legacy CA certificates known to every default HTTPS connection
     * of this process (Radio Browser API, playlist/status checks and ExoPlayer's
     * DefaultHttpDataSource all open plain HttpsURLConnections). Must be called once
     * early in Application.onCreate().
     */
    public static void installExtendedTrust(Context context) {
        try {
            SSLSocketFactory factory = getExtendedSslSocketFactory(context);
            if (factory != null) {
                HttpsURLConnection.setDefaultSSLSocketFactory(factory);
                Log.i(TAG, "Installed extended SSL socket factory for legacy Android");
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not install extended SSL socket factory", e);
        }
    }

    /**
     * Android 6 ships with an outdated list of system CAs. Some weather/geocoding
     * endpoints use newer roots (ISRG Root X1, HARICA RootCA 2015), so we combine
     * the system trust store with the roots bundled in res/raw for this legacy build.
     */
    public static synchronized SSLSocketFactory getExtendedSslSocketFactory(Context context) {
        if (extendedSslSocketFactory != null) {
            return extendedSslSocketFactory;
        }
        try {
            TrustManagerFactory systemFactory = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            systemFactory.init((KeyStore) null);
            final X509TrustManager systemManager =
                    findX509TrustManager(systemFactory.getTrustManagers());

            KeyStore extraStore = KeyStore.getInstance(KeyStore.getDefaultType());
            extraStore.load(null, null);
            CertificateFactory certificateFactory = CertificateFactory.getInstance("X.509");
            int[] certificateResources = new int[]{
                    R.raw.isrg_root_x1,
                    R.raw.harica_root_ca_2015
            };
            for (int i = 0; i < certificateResources.length; i++) {
                try (InputStream in = context.getResources().openRawResource(certificateResources[i])) {
                    Certificate certificate = certificateFactory.generateCertificate(in);
                    extraStore.setCertificateEntry("nightdream_extra_ca_" + i, certificate);
                } catch (Exception e) {
                    Log.w(TAG, "Could not load bundled CA resource " + certificateResources[i], e);
                }
            }
            TrustManagerFactory extraFactory = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            extraFactory.init(extraStore);
            final X509TrustManager extraManager =
                    findX509TrustManager(extraFactory.getTrustManagers());

            X509TrustManager combinedManager = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    if (systemManager != null) {
                        systemManager.checkClientTrusted(chain, authType);
                    } else if (extraManager != null) {
                        extraManager.checkClientTrusted(chain, authType);
                    }
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType)
                        throws CertificateException {
                    CertificateException firstError = null;
                    if (systemManager != null) {
                        try {
                            systemManager.checkServerTrusted(chain, authType);
                            return;
                        } catch (CertificateException e) {
                            firstError = e;
                        }
                    }
                    if (extraManager != null) {
                        try {
                            extraManager.checkServerTrusted(chain, authType);
                            return;
                        } catch (CertificateException e) {
                            if (firstError == null) firstError = e;
                        }
                    }
                    throw firstError != null
                            ? firstError
                            : new CertificateException("No trust manager accepted the server certificate");
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    List<X509Certificate> issuers = new ArrayList<>();
                    if (systemManager != null) {
                        for (X509Certificate cert : systemManager.getAcceptedIssuers()) {
                            issuers.add(cert);
                        }
                    }
                    if (extraManager != null) {
                        for (X509Certificate cert : extraManager.getAcceptedIssuers()) {
                            issuers.add(cert);
                        }
                    }
                    return issuers.toArray(new X509Certificate[0]);
                }
            };

            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[]{combinedManager}, null);
            extendedSslSocketFactory = sslContext.getSocketFactory();
        } catch (Exception e) {
            Log.e(TAG, "Could not create extended SSL context", e);
        }
        return extendedSslSocketFactory;
    }

    private void createLockFile(File lockFileToCreate) {
        long now = System.currentTimeMillis();
        Log.i(TAG, "lockFile: " + lockFileToCreate.getName() + " " + now);
        storeCacheFile(lockFileToCreate, String.valueOf(now));
    }
}
