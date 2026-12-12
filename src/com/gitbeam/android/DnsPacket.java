package com.gitbeam.android;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class DnsPacket {

    public static final class Query {
        public int id;
        public String name;
        public int type;
        public int qEnd;
    }

    private DnsPacket() {
    }

    public static Query parse(byte[] pkt, int off, int len) {
        try {
            if (len < 12) {
                return null;
            }
            int flags = ((pkt[off + 2] & 0xFF) << 8) | (pkt[off + 3] & 0xFF);
            if ((flags & 0x8000) != 0) {
                return null;
            }
            int qd = ((pkt[off + 4] & 0xFF) << 8) | (pkt[off + 5] & 0xFF);
            if (qd < 1) {
                return null;
            }
            Query q = new Query();
            q.id = ((pkt[off] & 0xFF) << 8) | (pkt[off + 1] & 0xFF);

            int p = off + 12;
            StringBuilder sb = new StringBuilder();
            int guard = 0;
            while (true) {
                if (p >= off + len) {
                    return null;
                }
                int labelLen = pkt[p] & 0xFF;
                p++;
                if (labelLen == 0) {
                    break;
                }
                if ((labelLen & 0xC0) != 0) {
                    return null;
                }
                if (p + labelLen > off + len) {
                    return null;
                }
                if (sb.length() > 0) {
                    sb.append('.');
                }
                sb.append(new String(pkt, p, labelLen, StandardCharsets.ISO_8859_1));
                p += labelLen;
                if (++guard > 128) {
                    return null;
                }
            }
            if (p + 4 > off + len) {
                return null;
            }
            q.type = ((pkt[p] & 0xFF) << 8) | (pkt[p + 1] & 0xFF);
            p += 4;
            q.name = sb.toString();
            q.qEnd = p - off;
            return q;
        } catch (Exception e) {
            return null;
        }
    }

    public static byte[] answers(byte[] pkt, int off, Query q, List<String> ips, int ttl) {
        try {
            int count = 0;
            for (String ip : ips) {
                if (literal(ip) != null) {
                    count++;
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            header(out, q.id, count);
            out.write(pkt, off + 12, q.qEnd - 12);
            for (String ip : ips) {
                byte[] a = literal(ip);
                if (a == null) {
                    continue;
                }
                out.write(0xC0);
                out.write(0x0C);
                out.write(0x00);
                out.write(0x01);
                out.write(0x00);
                out.write(0x01);
                out.write((ttl >> 24) & 0xFF);
                out.write((ttl >> 16) & 0xFF);
                out.write((ttl >> 8) & 0xFF);
                out.write(ttl & 0xFF);
                out.write(0x00);
                out.write(0x04);
                out.write(a);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    public static byte[] empty(byte[] pkt, int off, Query q) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            header(out, q.id, 0);
            out.write(pkt, off + 12, q.qEnd - 12);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    public static byte[] servfail(byte[] pkt, int off, Query q) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write((q.id >> 8) & 0xFF);
            out.write(q.id & 0xFF);
            out.write(0x81);
            out.write(0x82);
            out.write(0x00);
            out.write(0x01);
            out.write(0x00);
            out.write(0x00);
            out.write(0x00);
            out.write(0x00);
            out.write(0x00);
            out.write(0x00);
            out.write(pkt, off + 12, q.qEnd - 12);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static void header(ByteArrayOutputStream out, int id, int answerCount) throws Exception {
        out.write((id >> 8) & 0xFF);
        out.write(id & 0xFF);
        out.write(0x81);
        out.write(0x80);
        out.write(0x00);
        out.write(0x01);
        out.write((answerCount >> 8) & 0xFF);
        out.write(answerCount & 0xFF);
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
    }

    private static byte[] literal(String ip) {
        try {
            byte[] a = InetAddress.getByName(ip).getAddress();
            return a != null && a.length == 4 ? a : null;
        } catch (Exception e) {
            return null;
        }
    }
}
