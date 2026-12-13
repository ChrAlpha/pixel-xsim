# Keep daemon entry point invoked via app_process
-keep class dev.chralpha.pixelxsim.daemon.XsimDaemon {
    public static void main(java.lang.String[]);
}
-keep class dev.chralpha.pixelxsim.daemon.** { *; }
-keep class dev.chralpha.pixelxsim.broker.XsimConfigBrokerInstrumentation { *; }
-keep class dev.chralpha.pixelxsim.ipc.XsimBinderProvider { *; }
