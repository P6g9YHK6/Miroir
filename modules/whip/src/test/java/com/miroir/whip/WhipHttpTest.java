package com.miroir.whip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The WHIP HTTP flow against a small local server. */
public class WhipHttpTest {
    private ServerSocket server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private volatile int code = 201;

    /** One request per connection: its method, path, Authorization, Content-Type and body are noted. */
    @Before public void up() throws Exception {
        server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket c = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                    String[] request = in.readLine().split(" ");
                    Map<String, String> headers = new HashMap<>();
                    for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                        int colon = line.indexOf(':');
                        headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                    }
                    int length = headers.containsKey("content-length") ? Integer.parseInt(headers.get("content-length")) : 0;
                    char[] body = new char[length];
                    for (int got = 0; got < length; ) got += in.read(body, got, length - got);
                    seen.add(request[0] + " " + request[1] + " " + headers.get("authorization") + " "
                        + headers.get("content-type") + " " + new String(body));
                    String answer = "v=0\r\n";
                    String reply = request[0].equals("POST")
                        ? code == 201
                            ? "HTTP/1.1 201 Created\r\nLocation: session/42\r\nContent-Type: application/sdp\r\nContent-Length: "
                                + answer.length() + "\r\nConnection: close\r\n\r\n" + answer
                            : "HTTP/1.1 " + code + " No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        : "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                    OutputStream os = c.getOutputStream();
                    os.write(reply.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                } catch (Exception ignored) {
                    // closed
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @After public void down() throws Exception { server.close(); }

    private String base() { return "http://127.0.0.1:" + server.getLocalPort(); }

    @Test public void postsTheOfferWithTheToken() throws Exception {
        WhipHttp.Session s = WhipHttp.post(base() + "/live/whip", "s3cret", "v=0 offer");
        assertEquals("v=0\r\n", s.answer);
        // A relative Location is the endpoint's
        assertEquals(base() + "/live/session/42", s.location);
        assertEquals("POST /live/whip Bearer s3cret application/sdp v=0 offer", seen.get(0));
        WhipHttp.delete(s.location, "s3cret");
        assertEquals("DELETE /live/session/42 Bearer s3cret null ", seen.get(1));
    }

    /** Without a token, no Authorization at all (RFC 9725 4.7.1). */
    @Test public void noTokenNoAuthorization() throws Exception {
        WhipHttp.post(base() + "/whip", "", "o");
        assertEquals("POST /whip null application/sdp o", seen.get(0));
    }

    @Test public void aRefusalSaysItsCode() {
        code = 401;
        try {
            WhipHttp.post(base() + "/whip", "bad", "o");
            fail();
        } catch (WhipHttp.Refused e) {
            assertEquals(401, e.code);
            assertEquals("HTTP 401", e.getMessage());
        } catch (Exception e) {
            fail(e.toString());
        }
    }

    @Test public void onlyHttp() {
        try {
            WhipHttp.post("file:///etc/passwd", null, "o");
            fail();
        } catch (Exception e) {
            assertEquals("Not an http(s) URL", e.getMessage());
        }
    }

    @Test public void deleteWithoutASessionDoesNothing() {
        WhipHttp.delete(null, "t");
        assertNull(seen.isEmpty() ? null : seen.get(0));
    }
}
