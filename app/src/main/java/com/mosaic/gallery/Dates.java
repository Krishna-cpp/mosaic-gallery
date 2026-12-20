package com.mosaic.gallery;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out when a photo was really taken.
 *
 * Photos restored from a backup often lose their "date taken", so the phone
 * shows the day they were copied over. Their file names usually still carry
 * the real date (IMG_20250812_..., IMG-20250812-WA0001, Screenshot_2025-08-12...,
 * or a millisecond timestamp like 1723456789012.jpg), so we read that instead.
 */
final class Dates {
    private static final long DAY = 86_400_000L;
    private static final Pattern EPOCH = Pattern.compile("(?<!\\d)(1[3-9]\\d{11})(?!\\d)");
    private static final Pattern YMD = Pattern.compile(
            "(?<!\\d)((?:19|20)\\d\\d)[-_.]?(\\d\\d)[-_.]?(\\d\\d)(?:[ _T-]?(\\d\\d)[.:-]?(\\d\\d)[.:-]?(\\d\\d))?");

    private Dates() {}

    static long best(long taken, long added, long modified, String name) {
        long fromName = fromName(name);
        if (taken > 0) {
            // "taken" equal to the day it landed on the phone is a restore date, not a real one
            boolean looksRestored = added > 0 && Math.abs(taken - added) < 2 * DAY;
            if (fromName > 0 && looksRestored && Math.abs(fromName - taken) > 2 * DAY) return fromName;
            return taken;
        }
        if (fromName > 0) return fromName;
        if (modified > 0 && added > 0) return Math.min(modified, added);
        return Math.max(modified, added);
    }

    static long fromName(String name) {
        if (name == null || name.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        Matcher e = EPOCH.matcher(name);
        if (e.find()) {
            long t = Long.parseLong(e.group(1));
            if (t > 1_000_000_000_000L && t < now + DAY) return t;
        }
        Matcher m = YMD.matcher(name);
        while (m.find()) {
            int y = Integer.parseInt(m.group(1)), mo = Integer.parseInt(m.group(2)), d = Integer.parseInt(m.group(3));
            if (mo < 1 || mo > 12 || d < 1 || d > 31) continue;
            int h = 12, mi = 0, s = 0;
            if (m.group(4) != null) {
                h = Integer.parseInt(m.group(4));
                mi = Integer.parseInt(m.group(5));
                s = Integer.parseInt(m.group(6));
                if (h > 23 || mi > 59 || s > 59) { h = 12; mi = 0; s = 0; }
            }
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(y, mo - 1, d, h, mi, s);
            long t = c.getTimeInMillis();
            if (t < now + DAY) return t;
        }
        return 0;
    }
}
