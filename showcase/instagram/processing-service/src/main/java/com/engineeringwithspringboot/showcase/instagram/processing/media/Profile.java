package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Whether a colour profile (ICC.1) is Display P3, which iPhones' photos have: its red, green and blue are further out than sRGB's.
 * The ffmpeg of our image can't read profiles, but it can convert when it is told from what.
 */
final class Profile {

    private static final int XYZ = 0x58595a20;
    /** As profiles have them: seen in the light of D50. Public numbers, the same in every P3 profile up to rounding. */
    private static final double[][] P3 = {{0.5151, 0.2412, -0.0011}, {0.2920, 0.6922, 0.0419}, {0.1571, 0.0666, 0.7841}};
    private static final int[] NAMES = {0x7258595a, 0x6758595a, 0x6258595a};          // rXYZ, gXYZ, bXYZ
    private static final double NEARLY = 0.003;

    private Profile() {
    }

    static boolean isDisplayP3(ByteBuffer profile) {
        try {
            profile.order(ByteOrder.BIG_ENDIAN);
            int tags = Math.min(profile.getInt(128), 100);
            int found = 0;
            for (int i = 0; i < tags; i++) {
                int tag = 132 + 12 * i;
                for (int colour = 0; colour < 3; colour++) {
                    if (profile.getInt(tag) == NAMES[colour]) {
                        if (!near(profile, profile.getInt(tag + 4), P3[colour])) {
                            return false;
                        }
                        found++;
                    }
                }
            }
            return found == 3;
        } catch (IndexOutOfBoundsException e) {
            return false;                                // none that can be read: taken for sRGB, as browsers do
        }
    }

    private static boolean near(ByteBuffer profile, int at, double[] colour) {
        boolean near = profile.getInt(at) == XYZ;
        for (int i = 0; i < 3; i++) {
            near &= Math.abs(profile.getInt(at + 8 + 4 * i) / 65536.0 - colour[i]) < NEARLY;
        }
        return near;
    }
}
