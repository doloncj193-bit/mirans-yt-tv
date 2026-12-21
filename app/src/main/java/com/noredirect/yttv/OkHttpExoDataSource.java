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
 * ExoPlayer DataSource backed by OkHttp 3.12 + Conscrypt TLS that transparently
 * fetches 2 MB Range chunks so YouTube CDN does not throttle long single streams.
 */
public class OkHttpExoDataSource extends BaseDataSource {

    private static final long CHUNK_SIZE_BYTES = 2L * 1024L * 1024L;

    public static class Factory implements DataSource.Factory {
        private final OkHttpClient client;
        private final String webUserAgent;
        private final boolean disableChunking;

        public Factory(OkHttpClient client, String webUserAgent) {
            this(client, webUserAgent, false);
        }

        public Factory(OkHttpClient client, String webUserAgent, boolean disableChunking) {
            this.client = client;
            this.webUserAgent = webUserAgent;
            this.disableChunking = disableChunking;
        }

        @Override
        public DataSource createDataSource() {
            return new OkHttpExoDataSource(client, webUserAgent, disableChunking);
        }
    }

    private final OkHttpClient client;
    private final String webUserAgent;
    private final boolean disableChunking;

    @Nullable
    private DataSpec dataSpec;
    @Nullable
    private Response response;
    @Nullable
    private InputStream responseStream;
    private boolean opened;
    private long currentOffset;
    private long requestedLength;
    private long totalBytesRead;
    private long chunkRemaining;
    private long totalEntityLength = C.LENGTH_UNSET;
    private boolean serverHonoredRange = true;

    public OkHttpExoDataSource(OkHttpClient client, String webUserAgent) {
        this(client, webUserAgent, false);
    }

    public OkHttpExoDataSource(OkHttpClient client, String webUserAgent, boolean disableChunking) {
        super(true);
        this.client = client;
        this.webUserAgent = webUserAgent;
        this.disableChunking = disableChunking;
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        this.dataSpec = dataSpec;
        this.currentOffset = dataSpec.position;
        this.requestedLength = dataSpec.length;
        this.totalBytesRead = 0;
        this.chunkRemaining = 0;
        this.totalEntityLength = C.LENGTH_UNSET;
        this.serverHonoredRange = true;

        transferInitializing(dataSpec);
        if (!openNextChunk()) {
            opened = true;
            transferStarted(dataSpec);
            return 0;
        }
        opened = true;
        transferStarted(dataSpec);

        if (requestedLength != C.LENGTH_UNSET) {
            return requestedLength;
        }
        if (totalEntityLength != C.LENGTH_UNSET) {
            return Math.max(0L, totalEntityLength - dataSpec.position);
        }
        return C.LENGTH_UNSET;
    }

    private boolean openNextChunk() throws IOException {
        closeConnectionQuietly();

        if (dataSpec == null) {
            return false;
        }
        if (requestedLength != C.LENGTH_UNSET && totalBytesRead >= requestedLength) {
            return false;
        }
        if (totalEntityLength != C.LENGTH_UNSET && currentOffset >= totalEntityLength) {
            return false;
        }

        long chunkLen = CHUNK_SIZE_BYTES;
        if (requestedLength != C.LENGTH_UNSET) {
            chunkLen = Math.min(chunkLen, requestedLength - totalBytesRead);
        }
        if (totalEntityLength != C.LENGTH_UNSET) {
            chunkLen = Math.min(chunkLen, totalEntityLength - currentOffset);
        }
        if (chunkLen <= 0) {
            return false;
        }

        long rangeEnd = currentOffset + chunkLen - 1;
        String url = dataSpec.uri.toString();
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", resolveUserAgentForUrl(url, webUserAgent));
        if (disableChunking) {
            if (currentOffset > 0 || requestedLength != C.LENGTH_UNSET) {
                String range = requestedLength != C.LENGTH_UNSET
                        ? "bytes=" + currentOffset + "-" + (currentOffset + requestedLength - 1)
                        : "bytes=" + currentOffset + "-";
                builder.header("Range", range);
            }
        } else {
            builder.header("Range", "bytes=" + currentOffset + "-" + rangeEnd);
        }

        response = client.newCall(builder.build()).execute();
        int code = response.code();
        if (code == 416) {
            // Reached end of entity cleanly.
            closeConnectionQuietly();
            return false;
        }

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

        if (totalEntityLength == C.LENGTH_UNSET) {
            long parsedTotal = parseTotalFromContentRange(response.header("Content-Range"));
            if (parsedTotal > 0) {
                totalEntityLength = parsedTotal;
            } else if (code == 200 && body.contentLength() > 0 && currentOffset == 0) {
                totalEntityLength = body.contentLength();
            }
        }
        serverHonoredRange = (code == 206);

        responseStream = body.byteStream();
        long bodyLen = body.contentLength();
        if (disableChunking || (!serverHonoredRange && currentOffset == 0)) {
            chunkRemaining = bodyLen > 0 ? bodyLen : Long.MAX_VALUE;
        } else {
            chunkRemaining = bodyLen > 0 ? bodyLen : chunkLen;
        }
        return true;
    }

    private static long parseTotalFromContentRange(@Nullable String contentRange) {
        if (contentRange == null) {
            return C.LENGTH_UNSET;
        }
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= contentRange.length()) {
            return C.LENGTH_UNSET;
        }
        String totalPart = contentRange.substring(slash + 1).trim();
        if ("*".equals(totalPart)) {
            return C.LENGTH_UNSET;
        }
        try {
            return Long.parseLong(totalPart);
        } catch (NumberFormatException e) {
            return C.LENGTH_UNSET;
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws IOException {
        if (readLength == 0) {
            return 0;
        }
        if (requestedLength != C.LENGTH_UNSET && totalBytesRead >= requestedLength) {
            return C.RESULT_END_OF_INPUT;
        }

        while (true) {
            if (responseStream == null || chunkRemaining <= 0) {
                if (!openNextChunk()) {
                    return C.RESULT_END_OF_INPUT;
                }
            }

            int toRead = (int) Math.min(readLength, chunkRemaining);
            if (requestedLength != C.LENGTH_UNSET) {
                toRead = (int) Math.min(toRead, requestedLength - totalBytesRead);
            }
            if (toRead <= 0) {
                return C.RESULT_END_OF_INPUT;
            }

            int read = responseStream.read(buffer, offset, toRead);
            if (read == -1) {
                chunkRemaining = 0;
                closeConnectionQuietly();
                if (!disableChunking && serverHonoredRange
                        && totalEntityLength != C.LENGTH_UNSET && currentOffset < totalEntityLength) {
                    continue;
                }
                return C.RESULT_END_OF_INPUT;
            }

            currentOffset += read;
            totalBytesRead += read;
            chunkRemaining -= read;
            bytesTransferred(read);
            return read;
        }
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
