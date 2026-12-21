package com.noredirect.yttv;

import android.net.Uri;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.BaseDataSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.HttpDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Lightweight ExoPlayer DataSource backed by OkHttp 3.12 + Conscrypt TLS.
 * Sends a matching User-Agent only when appropriate and surfaces exact HTTP status codes.
 */
public class OkHttpExoDataSource extends BaseDataSource {

    public static class Factory implements DataSource.Factory {
        private final OkHttpClient client;
        private final String webUserAgent;

        public Factory(OkHttpClient client, String webUserAgent) {
            this.client = client;
            this.webUserAgent = webUserAgent;
        }

        @Override
        public DataSource createDataSource() {
            return new OkHttpExoDataSource(client, webUserAgent);
        }
    }

    private final OkHttpClient client;
    private final String webUserAgent;

    @Nullable
    private DataSpec dataSpec;
    @Nullable
    private Response response;
    @Nullable
    private InputStream responseStream;
    private boolean opened;
    private long bytesToRead;
    private long bytesRead;

    public OkHttpExoDataSource(OkHttpClient client, String webUserAgent) {
        super(true);
        this.client = client;
        this.webUserAgent = webUserAgent;
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        this.dataSpec = dataSpec;
        this.bytesRead = 0;
        transferInitializing(dataSpec);

        String url = dataSpec.uri.toString();
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", resolveUserAgentForUrl(url, webUserAgent));

        if (dataSpec.position > 0 || dataSpec.length != C.LENGTH_UNSET) {
            String range = dataSpec.length != C.LENGTH_UNSET
                    ? "bytes=" + dataSpec.position + "-" + (dataSpec.position + dataSpec.length - 1)
                    : "bytes=" + dataSpec.position + "-";
            builder.header("Range", range);
        }

        response = client.newCall(builder.build()).execute();
        int code = response.code();
        ResponseBody body = response.body();
        if (!response.isSuccessful() || body == null) {
            Map<String, List<String>> headers = response.headers() != null
                    ? response.headers().toMultimap()
                    : Collections.<String, List<String>>emptyMap();
            String msg = response.message();
            closeConnectionQuietly();
            throw new HttpDataSource.InvalidResponseCodeException(
                    code,
                    msg,
                    null,
                    headers,
                    dataSpec,
                    new byte[0]
            );
        }

        responseStream = body.byteStream();
        long contentLength = body.contentLength();
        if (dataSpec.length != C.LENGTH_UNSET) {
            bytesToRead = dataSpec.length;
        } else {
            bytesToRead = contentLength != -1 ? contentLength : C.LENGTH_UNSET;
        }

        opened = true;
        transferStarted(dataSpec);
        return bytesToRead;
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws IOException {
        if (readLength == 0) {
            return 0;
        }
        if (responseStream == null) {
            return C.RESULT_END_OF_INPUT;
        }
        if (bytesToRead != C.LENGTH_UNSET) {
            long remaining = bytesToRead - bytesRead;
            if (remaining <= 0) {
                return C.RESULT_END_OF_INPUT;
            }
            readLength = (int) Math.min(readLength, remaining);
        }
        int read = responseStream.read(buffer, offset, readLength);
        if (read == -1) {
            return C.RESULT_END_OF_INPUT;
        }
        bytesRead += read;
        bytesTransferred(read);
        return read;
    }

    @Nullable
    @Override
    public Uri getUri() {
        if (response != null) {
            return Uri.parse(response.request().url().toString());
        }
        return dataSpec != null ? dataSpec.uri : null;
    }

    @Override
    public void close() {
        dataSpec = null;
        closeConnectionQuietly();
        if (opened) {
            opened = false;
            transferEnded();
        }
    }

    private static String resolveUserAgentForUrl(String url, String fallbackWebUa) {
        if (url.contains("c=EgVo2aDSNQ")) {
            return "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; GB)";
        }
        if (url.contains("c=ANDROID")) {
            return "com.google.android.youtube/19.28.35 (Linux; U; Android 14) gzip";
        }
        if (url.contains("c=IOS")) {
            return "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)";
        }
        return (fallbackWebUa != null && !fallbackWebUa.isEmpty())
                ? fallbackWebUa
                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    }

    private void closeConnectionQuietly() {
        if (responseStream != null) {
            try {
                responseStream.close();
            } catch (IOException ignored) {
            }
            responseStream = null;
        }
        if (response != null) {
            response.close();
            response = null;
        }
    }
}
