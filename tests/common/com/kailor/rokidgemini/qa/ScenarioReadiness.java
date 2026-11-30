package com.kailor.rokidgemini.qa;

/** A previous session's Live stage can never establish readiness for a newer photo. */
public final class ScenarioReadiness {
    private ScenarioReadiness() {}
    public static boolean isCurrentLive(int sequence, int helperSequence, int stage, boolean sessionActive) {
        return sequence >= 0 && helperSequence == sequence && stage == 4 && sessionActive;
    }
    public static boolean isExpectedLive(int expected, int sequence, int helperSequence, int stage, boolean sessionActive) {
        return sequence >= expected && isCurrentLive(sequence, helperSequence, stage, sessionActive);
    }
}
