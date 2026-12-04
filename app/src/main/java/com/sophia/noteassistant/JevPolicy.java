package com.sophia.noteassistant;

import java.util.List;
import java.util.Locale;

/**
 * Pure Jev routing policy (no Android / network deps, unit tested).
 *
 * Measured 2026-12-04 with the user's jevmodel.org key: endpoint must be
 * jevmodel.org/v1/systemone and model must be jev-latest (pinning
 * jev-1.14.0 returns 402 there; jev-latest resolves to jev-1.14.0).
 * 28-case bench: Jev 23/28 vs local 21/28; Jev misses were 3 compound
 * sentences answered as a single type and 2 vague sentences answered
 * task at 58%/63% confidence. Hence: compound noul >= 0.7 splits via
 * local Router, and confidence < 0.65 goes to confirm instead of
 * creating. Negation (cancel) outranks both.
 */
public class JevPolicy {
    public static final String ENDPOINT_JEVMODEL = "https://jevmodel.org/v1/systemone";
    public static final String ENDPOINT_TYPESAFE = "https://api.typesafe.ai/v1/systemone";
    public static final String ID_JEVMODEL = "jevmodel";
    public static final String ID_TYPESAFE = "typesafe";
    public static final String DEFAULT_ENDPOINT_ID = ID_JEVMODEL;
    public static final String DEFAULT_MODEL = "jev-latest";

    public static final double NEGATION_THRESHOLD = 0.7;
    public static final double COMPOUND_THRESHOLD = 0.7;
    public static final double CONFIRM_BELOW = 0.65;

    /**
     * Normalize a stored endpoint choice to an id. Only the two known
     * endpoints are accepted: the key must never be sent to an arbitrary
     * URL, so anything unrecognized falls back to the default.
     */
    public static String endpointId(String stored) {
        if (stored == null) return DEFAULT_ENDPOINT_ID;
        String s = stored.trim().toLowerCase(Locale.US);
        if (s.equals(ID_TYPESAFE) || s.contains("api.typesafe.ai")) return ID_TYPESAFE;
        if (s.equals(ID_JEVMODEL) || s.contains("jevmodel.org")) return ID_JEVMODEL;
        return DEFAULT_ENDPOINT_ID;
    }

    public static String endpointUrl(String stored) {
        return ID_TYPESAFE.equals(endpointId(stored)) ? ENDPOINT_TYPESAFE : ENDPOINT_JEVMODEL;
    }

    /** Empty model -> jev-latest. Pinned jev-1.14.0 (the old v8 default,
     *  possibly already saved in prefs) -> jev-latest on jevmodel, where
     *  pinning returns 402; on TypeSafe official the pin is kept. */
    public static String normalizeModel(String model, String endpointStored) {
        String m = model == null ? "" : model.trim();
        if (m.isEmpty()) return DEFAULT_MODEL;
        if (m.equals("jev-1.14.0") && ID_JEVMODEL.equals(endpointId(endpointStored)))
            return DEFAULT_MODEL;
        return m;
    }

    public enum Kind { CANCEL, COMPOUND, CONFIRM, SINGLE }

    public static class Outcome {
        public final Kind kind;
        public final String label; // cancel / a+b / confirm / type
        public Outcome(Kind kind, String label) { this.kind = kind; this.label = label; }
    }

    /**
     * Decide what a Jev decision means.
     * Order: cancel (negation) first, then compound split, then
     * low-confidence confirm, then the single Jev type.
     * localSplitTypes = types from Router.classifyAll (may be null/empty).
     * Note: a clear-but-low-confidence task (e.g. "Buy milk" at 57%)
     * lands in CONFIRM by design: ask rather than mis-file.
     */
    public static Outcome decide(String type, double confidence, double negation,
                                 double compound, List<String> localSplitTypes) {
        if (negation >= NEGATION_THRESHOLD)
            return new Outcome(Kind.CANCEL, "cancel");
        if (compound >= COMPOUND_THRESHOLD
                && localSplitTypes != null && localSplitTypes.size() > 1) {
            StringBuilder sb = new StringBuilder();
            for (String t : localSplitTypes) {
                if (sb.length() > 0) sb.append('+');
                sb.append(t);
            }
            return new Outcome(Kind.COMPOUND, sb.toString());
        }
        if ("confirm".equals(type) || confidence < CONFIRM_BELOW)
            return new Outcome(Kind.CONFIRM, "confirm");
        return new Outcome(Kind.SINGLE, type == null ? "" : type);
    }
}
