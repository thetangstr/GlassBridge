package com.kailor.rokidgemini.qa;

/** Regression for the observed false pass: new sequence paired with stale stage=LIVE. */
public final class ReadinessChecks {
    public static void main(String[] args) {
        check(ScenarioReadiness.isExpectedLive(2, 2, 2, 4, true), "current Live ready");
        check(ScenarioReadiness.isExpectedLive(2, 3, 3, 4, true), "newer current session ready");
        check(!ScenarioReadiness.isExpectedLive(2, 2, 1, 4, true), "old Live stage must not validate a newer request");
        check(!ScenarioReadiness.isExpectedLive(2, 2, -1, 4, true), "cancelled helper must not validate stale Live stage");
        check(!ScenarioReadiness.isExpectedLive(2, 2, 2, 2, true), "thinking is not Live");
        check(!ScenarioReadiness.isExpectedLive(2, 2, 2, 6, true), "readout is not Live");
        check(!ScenarioReadiness.isExpectedLive(2, 1, 1, 4, true), "previous sequence below expected");
        check(!ScenarioReadiness.isExpectedLive(2, 2, 2, 4, false), "disconnected session is not ready");
        check(!ScenarioReadiness.isCurrentLive(-1, -1, 4, true), "invalid sequence is not ready");
        System.out.println("PASS 9 current-session readiness regression cases");
    }
    private static void check(boolean pass, String message) { if (!pass) throw new AssertionError(message); }
}
