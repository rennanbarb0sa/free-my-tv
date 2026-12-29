package io.freemytv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/** RClean: the Perfil infantil's PIN, plain Java (tested in tests/GamesLogicTest). Only a salted hash is kept. */
final class KidsPin {
    private KidsPin() {}

    static final int LENGTH = 4, TRIES = 5;
    static final long LOCK_MS = 60_000;

    static boolean valid(String pin) {
        if (pin == null || pin.length() != LENGTH) return false;
        for (int i = 0; i < pin.length(); i++) if (pin.charAt(i) < '0' || pin.charAt(i) > '9') return false;
        return true;
    }

    static String newSalt() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return hex(b);
    }

    static String hash(String salt, String pin) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            return hex(d.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Compares in constant time. */
    static boolean matches(String salt, String stored, String pin) {
        if (!valid(pin) || salt == null || stored == null || salt.isEmpty()) return false;
        return MessageDigest.isEqual(hash(salt, pin).getBytes(StandardCharsets.US_ASCII),
                stored.getBytes(StandardCharsets.US_ASCII));
    }

    /** Wrong tries: after TRIES in a row, nothing is checked for LOCK_MS. */
    static final class Guard {
        private int wrong;
        private long lockedUntil;

        long waitMs(long now) {
            return Math.max(0, lockedUntil - now);
        }

        /** Records a try's result; returns false while locked (the try didn't count). */
        boolean record(long now, boolean right) {
            if (waitMs(now) > 0) return false;
            if (right) wrong = 0;
            else if (++wrong >= TRIES) {
                wrong = 0;
                lockedUntil = now + LOCK_MS;
            }
            return true;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 255));
        return s.toString();
    }
}
