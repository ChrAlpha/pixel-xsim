package dev.chralpha.pixelxsim.daemon;

/**
 * Kernel-authenticated Binder IPC exposed by the UID 2000 XsimDaemon (running via app_process)
 * to the pixel-xsim app process. Every method validates Binder.getCallingUid() against the app UID.
 */
interface IXsimDaemon {
    int getVersionCode();
    int getPid();
    int getUid();
    long getStartTimeMillis();

    boolean isWatchdogEnabled();
    void setWatchdogEnabled(boolean enabled);

    /** Returns the latest observation as a JSON-encoded DaemonSnapshot; probes only when none exists yet. */
    String getStatusJson();

    /** Runs full repair cycle (CarrierConfig overrides + hidden switches + VPN exclusion + iwlan kick if needed). Returns JSON list of HealEvent. */
    String runFixAll();

    /** Performs a seamless cross-SIM toggle kick to force iwlan to re-register its network callback. Returns JSON list of HealEvent. */
    String runKickIwlan();

    /** Adds or removes com.google.android.iwlan from VPN by Google exclusion list. Returns JSON list of HealEvent. */
    String setIwlanVpnExcluded(boolean excluded);

    /** Sets autoDataSwitch and/or crossSimCallingEnabled on a specific subId. Returns JSON list of HealEvent. */
    String setSubSwitches(int subId, boolean autoDataSwitch, boolean crossSim);

    /** Returns recent daemon log entries as JSON list of HealEvent. */
    String getRecentEventsJson();

    /** Cleanly stops the UID 2000 daemon process. */
    void shutdown();

    void confirmPair(int dataSubId, int callingSubId);
    /** Returns JSON HealEvent list for this operation only. */
    String restoreChanges();
    String resetCarrierConfig(int subId);

    /** Observes now (including the dumpsys-backed detail probe) and returns the JSON-encoded DaemonSnapshot. */
    String refreshStatus();
    /** Returns the JSON list of TimelineEntry recorded after sinceMs, oldest first. */
    String getTimelineJson(long sinceMs);
}
