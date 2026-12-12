package com.gitbeam.android;

/** Builds the IPv4/UDP reply packet that we write back into the tunnel. */
final class Udp {

    private Udp() {
    }

    /**
     * Swaps the addresses and ports of {@code query} and appends {@code payload}.
     * The UDP checksum is left at zero, which IPv4 allows.
     */
    static byte[] reply(byte[] query, int sourcePort, int destPort, byte[] payload) {
        int total = 20 + 8 + payload.length;
        byte[] packet = new byte[total];

        packet[0] = 0x45;
        packet[2] = (byte) (total >> 8);
        packet[3] = (byte) total;
        packet[8] = 64;
        packet[9] = 17;
        System.arraycopy(query, 16, packet, 12, 4);
        System.arraycopy(query, 12, packet, 16, 4);

        int sum = 0;
        for (int i = 0; i < 20; i += 2) {
            sum += ((packet[i] & 0xFF) << 8) | (packet[i + 1] & 0xFF);
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        int checksum = ~sum & 0xFFFF;
        packet[10] = (byte) (checksum >> 8);
        packet[11] = (byte) checksum;

        packet[20] = (byte) (destPort >> 8);
        packet[21] = (byte) destPort;
        packet[22] = (byte) (sourcePort >> 8);
        packet[23] = (byte) sourcePort;
        int udpLength = 8 + payload.length;
        packet[24] = (byte) (udpLength >> 8);
        packet[25] = (byte) udpLength;

        System.arraycopy(payload, 0, packet, 28, payload.length);
        return packet;
    }
}
