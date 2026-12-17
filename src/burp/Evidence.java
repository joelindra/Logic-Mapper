package burp;

import burp.api.montoya.core.ByteArray;
import burp.api.montoya.http.HttpService;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** An immutable snapshot of bytes supplied by Montoya, or a local attachment. */
record Evidence(
        String id,
        String time,
        String kind,
        String note,
        String host,
        int port,
        boolean tls,
        String data,
        String response,
        String sha256) {
    static Evidence capture(HttpRequestResponse pair, String kind, String note) {
        HttpRequest req = pair.request();
        HttpService svc = req.httpService();
        return create(
                kind,
                note,
                svc.host(),
                svc.port(),
                svc.secure(),
                req.toByteArray().getBytes(),
                pair.response() == null ? null : pair.response().toByteArray().getBytes());
    }

    static Evidence create(
            String kind,
            String note,
            String host,
            int port,
            boolean tls,
            byte[] data,
            byte[] response) {
        Base64.Encoder b = Base64.getEncoder();
        Evidence e =
                new Evidence(
                        Assessment.id(),
                        Instant.now().toString(),
                        kind,
                        note,
                        host,
                        port,
                        tls,
                        b.encodeToString(data),
                        response == null ? null : b.encodeToString(response),
                        "");
        return new Evidence(
                e.id, e.time, kind, note, host, port, tls, e.data, e.response, e.digest());
    }

    boolean original() {
        return "Original".equals(kind) || "Legacy".equals(kind) || "Mock".equals(kind);
    }

    boolean http() {
        return original() || "Revision".equals(kind);
    }

    byte[] bytes() {
        return Base64.getDecoder().decode(data);
    }

    HttpRequestResponse message() {
        HttpRequest req =
                HttpRequest.httpRequest(
                        HttpService.httpService(host, port, tls), ByteArray.byteArray(bytes()));
        HttpResponse resp =
                response == null
                        ? null
                        : HttpResponse.httpResponse(
                                ByteArray.byteArray(Base64.getDecoder().decode(response)));
        return HttpRequestResponse.httpRequestResponse(req, resp);
    }

    String digest() {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (String item :
                    List.of(
                            id,
                            time,
                            kind,
                            note,
                            host,
                            String.valueOf(port),
                            String.valueOf(tls),
                            data,
                            response == null ? "-" : response)) {
                byte[] bytes = item.getBytes(StandardCharsets.UTF_8);
                d.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                d.update(bytes);
            }
            return HexFormat.of().formatHex(d.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    void verify() {
        Assessment.require(
                UUID.fromString(id).toString().equals(id)
                        && (http() || "Attachment".equals(kind))
                        && digest().equals(sha256),
                "Invalid or changed evidence");
        if (http())
            Assessment.require(
                    !host.isBlank() && port > 0 && port <= 65535, "Invalid HTTP service");
        Instant.parse(time);
        bytes();
        if (response != null) Base64.getDecoder().decode(response);
    }

    @Override
    public String toString() {
        return kind + " · " + time.substring(0, 19) + " UTC · " + note;
    }
}
