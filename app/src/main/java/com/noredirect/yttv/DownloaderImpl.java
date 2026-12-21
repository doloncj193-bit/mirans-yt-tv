package com.noredirect.yttv;

import androidx.annotation.NonNull;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

/**
 * OkHttp 3.12-backed Downloader for NewPipeExtractor (compatible with Android 4.4 / API 19).
 */
public class DownloaderImpl extends Downloader {

    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static DownloaderImpl instance;
    private final OkHttpClient client;

    private DownloaderImpl(OkHttpClient client) {
        this.client = client;
    }

    public static synchronized DownloaderImpl init(OkHttpClient client) {
        if (instance == null) {
            instance = new DownloaderImpl(client);
        }
        return instance;
    }

    @Override
    public Response execute(@NonNull Request request) throws IOException, ReCaptchaException {
        String httpMethod = request.httpMethod();
        String url = request.url();
        Map<String, List<String>> headers = request.headers();
        byte[] dataToSend = request.dataToSend();

        Headers.Builder okHeaders = new Headers.Builder();
        boolean hasUserAgent = false;
        if (headers != null) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                String key = entry.getKey();
                if ("User-Agent".equalsIgnoreCase(key)) {
                    hasUserAgent = true;
                }
                for (String value : entry.getValue()) {
                    okHeaders.add(key, value);
                }
            }
        }
        if (!hasUserAgent) {
            okHeaders.add("User-Agent", USER_AGENT);
        }

        RequestBody body = null;
        if (dataToSend != null && dataToSend.length > 0) {
            MediaType mediaType = MediaType.parse("application/x-www-form-urlencoded; charset=utf-8");
            if (headers != null && headers.containsKey("Content-Type")) {
                List<String> ct = headers.get("Content-Type");
                if (ct != null && !ct.isEmpty()) {
                    MediaType parsed = MediaType.parse(ct.get(0));
                    if (parsed != null) {
                        mediaType = parsed;
                    }
                }
            }
            body = RequestBody.create(mediaType, dataToSend);
        } else if ("POST".equalsIgnoreCase(httpMethod) || "PUT".equalsIgnoreCase(httpMethod)) {
            body = RequestBody.create(null, new byte[0]);
        }

        okhttp3.Request okRequest = new okhttp3.Request.Builder()
                .url(url)
                .headers(okHeaders.build())
                .method(httpMethod, body)
                .build();

        try (okhttp3.Response okResponse = client.newCall(okRequest).execute()) {
            if (okResponse.code() == 429) {
                throw new ReCaptchaException("reCaptcha Challenge requested", url);
            }
            ResponseBody responseBody = okResponse.body();
            String bodyString = responseBody != null ? responseBody.string() : "";
            return new Response(
                    okResponse.code(),
                    okResponse.message(),
                    okResponse.headers().toMultimap(),
                    bodyString,
                    okResponse.request().url().toString()
            );
        }
    }
}
