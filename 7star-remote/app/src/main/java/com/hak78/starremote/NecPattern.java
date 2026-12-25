package com.hak78.starremote;
public final class NecPattern {
    public static final int CARRIER_HZ = 38000;
    private NecPattern() {}
    public static int[] build(int address, int command) {
        int[] bytes = {address & 0xFF, (~address) & 0xFF, command & 0xFF, (~command) & 0xFF};
        int[] p = new int[67]; int i = 0;
        p[i++] = 9000; p[i++] = 4500;
        for (int b : bytes) for (int bit = 0; bit < 8; bit++) {
            p[i++] = 560; p[i++] = ((b >> bit) & 1) == 1 ? 1690 : 560;
        }
        p[i] = 560; return p;
    }
    // NEC repeat frame: 9ms leader mark, 2.25ms space, 560us mark.
    // Sent after a full frame while a real remote button stays held.
    public static int[] buildRepeat() {
        return new int[] {9000, 2250, 560};
    }
}
