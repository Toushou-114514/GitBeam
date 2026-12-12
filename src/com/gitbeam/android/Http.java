package com.gitbeam.android;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Minimal HTTP/1.1 response reader, only enough for the DoH JSON endpoints. */
final class Http {

    private Http() {
    }

    /** Reads one HTTP/1.1 response and returns the body, or null when the status is not 200. */
    static String readResponse(InputStream in) throws Exception {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        byte[] tail = new byte[4];
        boolean complete = false;
        while (head.size() < 8192) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            head.write(b);
            tail[0] = tail[1];
            tail[1] = tail[2];
            tail[2] = tail[3];
            tail[3] = (byte) b;
            if (tail[0] == '\r' && tail[1] == '\n' && tail[2] == '\r' && tail[3] == '\n') {
                complete = true;
                break;
            }
        }
        if (!complete) {
            return null;
        }
        String text = new String(head.toByteArray(), StandardCharsets.US_ASCII);
        int split = text.indexOf("\r\n\r\n");
        if (split < 0) {
            return null;
        }
        String headers = text.substring(0, split);
        if (!headers.startsWith("HTTP/")) {
            return null;
        }
        int space = headers.indexOf(' ');
        if (space < 0 || space + 4 > headers.length()
                || !"200".equals(headers.substring(space + 1, space + 4))) {
            return null;
        }
        String lower = headers.toLowerCase(Locale.US);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (lower.contains("transfer-encoding: chunked")) {
            while (body.size() < 65536) {
                String line = readLine(in);
                if (line == null) {
                    break;
                }
                int semicolon = line.indexOf(';');
                if (semicolon >= 0) {
                    line = line.substring(0, semicolon);
                }
                int size;
                try {
                    size = Integer.parseInt(line.trim(), 16);
                } catch (Exception e) {
                    break;
                }
                if (size <= 0) {
                    break;
                }
                if (!copy(in, body, size)) {
                    break;
                }
                readLine(in);
            }
        } else {
            int length = contentLength(lower);
            if (length >= 0) {
                copy(in, body, Math.min(length, 65536));
            } else {
                try {
                    copy(in, body, 65536);
                } catch (SocketTimeoutException ignored) {
                }
            }
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8);
    }

    static int contentLength(String headers) {
        int index = headers.indexOf("content-length:");
        if (index < 0) {
            return -1;
        }
        int end = headers.indexOf('\r', index);
        String value = (end < 0 ? headers.substring(index + 15)
                : headers.substring(index + 15, end)).trim();
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return -1;
        }
    }

    static String readLine(InputStream in) throws Exception {
        StringBuilder line = new StringBuilder();
        while (line.length() < 256) {
            int b = in.read();
            if (b < 0) {
                return line.length() == 0 ? null : line.toString();
            }
            if (b == '\n') {
                int length = line.length();
                if (length > 0 && line.charAt(length - 1) == '\r') {
                    line.setLength(length - 1);
                }
                return line.toString();
            }
            line.append((char) b);
        }
        return line.toString();
    }

    /** Copies exactly {@code count} bytes unless the stream ends first. */
    static boolean copy(InputStream in, ByteArrayOutputStream out, int count) throws Exception {
        byte[] buffer = new byte[4096];
        int remaining = count;
        while (remaining > 0) {
            int read = in.read(buffer, 0, Math.min(buffer.length, remaining));
            if (read < 0) {
                return false;
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
        return true;
    }
}
