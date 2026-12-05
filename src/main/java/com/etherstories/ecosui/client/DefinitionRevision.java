package com.etherstories.ecosui.client;

import java.util.Locale;

/** Lossless, dotted decimal representation of the negotiated definition fingerprint. */
final class DefinitionRevision {
    private DefinitionRevision() {}

    static String format(String hash) {
        if (hash == null || !hash.matches("[0-9a-fA-F]{16}")) return "—";
        return String.format(Locale.ROOT, "%05d.%05d.%05d.%05d",
                Integer.parseInt(hash.substring(0, 4), 16),
                Integer.parseInt(hash.substring(4, 8), 16),
                Integer.parseInt(hash.substring(8, 12), 16),
                Integer.parseInt(hash.substring(12, 16), 16));
    }
}
