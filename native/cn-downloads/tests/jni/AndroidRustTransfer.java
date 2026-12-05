package com.nuvio.app.features.downloads;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class AndroidRustTransfer {
    private native long createNative();
    private native void cancelNative(long handle);
    private native void releaseNative(long handle);
    private native int executeNative(long handle, String url, String headers, String file, String validator, Events events);

    private static final class Events {
        long total;
        long received;
        String validator;

        void headers(long total, String validator) {
            this.total = total;
            this.validator = validator;
        }

        void progress(long bytes, long total) {
            this.received = bytes;
            if (total != this.total) throw new AssertionError("Progress disagrees with headers");
        }
    }

    public static void main(String[] args) throws Exception {
        System.loadLibrary("cn_downloads");
        AndroidRustTransfer nativeTransport = new AndroidRustTransfer();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Path part = Files.createTempFile("cn-jni", ".part");
        long handle = nativeTransport.createNative();
        server.createContext("/episode", request -> {
            try (request) {
                if (!"bytes=3-".equals(request.getRequestHeaders().getFirst("Range"))
                    || !"\"same\"".equals(request.getRequestHeaders().getFirst("If-Range"))) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                byte[] tail = "def".getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("ETag", "\"same\"");
                request.getResponseHeaders().set("Content-Range", "bytes 3-5/6");
                request.sendResponseHeaders(206, tail.length);
                request.getResponseBody().write(tail);
            }
        });
        server.start();
        try {
            if (handle == 0) throw new AssertionError("JNI operation was not allocated");
            Files.writeString(part, "abc");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/episode";
            Events events = new Events();
            int code = nativeTransport.executeNative(handle, url, "{}", part.toString(), "\"same\"", events);
            if (code != 0 || events.total != 6 || events.received != 6
                || !"\"same\"".equals(events.validator) || !"abcdef".equals(Files.readString(part))) {
                throw new AssertionError("JNI transfer or callback failed: " + code);
            }
            nativeTransport.cancelNative(handle);
            int cancelled = nativeTransport.executeNative(handle, url, "{}", part.toString(), "\"same\"", new Events());
            if (cancelled != -2) throw new AssertionError("Expected JNI cancellation, got " + cancelled);
        } finally {
            nativeTransport.releaseNative(handle);
            server.stop(0);
            Files.deleteIfExists(part);
        }
    }
}
