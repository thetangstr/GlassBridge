package com.kailor.rokidgemini.qa;

/** Binder contract shared only by the scenario driver and scenario target flavor. */
public final class ScenarioWire {
    private ScenarioWire() {}
    public static final int VERSION = 1;
    public static final String TARGET = "com.kailor.rokidgemini.phone";
    public static final String SERVICE = "com.kailor.rokidgemini.phone.DeviceTestBridgeService";
    public static final String PERMISSION = TARGET + ".permission.SCENARIO_TEST";
    public static final String DESCRIPTOR = "com.kailor.rokidgemini.qa.ScenarioWire.v1";
    public static final int STATE = 1;
    public static final int REQUEST_PHOTO = 2;
    public static final int INJECT_AUDIO = 3;
    public static final int CANCEL_RECOGNITION = 4;
    public static final int DISCONNECT_TRANSPORT = 5;
    public static final int PROBE_AUDIO = 6;
    public static final int CANCEL_PROBE = 7;
    public static final int ACQUIRE_PROBE_LEASE = 8;
    public static final int STOP_PROBE = 9;
}
