package dev.chralpha.pixelxsim.daemon

/**
 * Shared IPC, broker, and daemon lifecycle constants used across `:daemon` and `:app`.
 */
object XsimContracts {
    const val BINDER_PROVIDER_AUTHORITY_SUFFIX = ".xsim.binder"
    const val BINDER_METHOD_DELIVER = "deliverBinder"
    const val BINDER_METHOD_CONTROL = "controlState"
    const val EXTRA_CONTROL_STATE = "xsim_control_state"

    /** Daemon → app provider call; `arg` is a JSON-encoded StatusAlert. */
    const val BINDER_METHOD_ALERT = "statusAlert"
    const val EXTRA_DAEMON_BINDER = "xsim_daemon_binder"
    const val EXTRA_CLIENT_TOKEN_BINDER = "xsim_client_token_binder"

    const val BROKER_INSTRUMENTATION_CLASS =
        "dev.chralpha.pixelxsim.broker.XsimConfigBrokerInstrumentation"
    const val BROKER_ARG_SUB_ID = "xsim_sub_id"
    const val BROKER_ARG_PERSISTENT = "xsim_persistent"
    const val BROKER_RESULT_ERROR = "xsim_error"
    const val INSTR_FLAG_NO_RESTART = 8

    const val WAKEUP_PORT_START = 41937
    const val WAKEUP_PORT_COUNT = 8
    const val WAKEUP_MAGIC = "XSIM"

    const val DAEMON_MAIN_CLASS = "dev.chralpha.pixelxsim.daemon.XsimDaemon"
    const val DAEMON_PID_FILE = "/data/local/tmp/pixel_xsim.pid"
    const val DAEMON_LOG_FILE = "/data/local/tmp/pixel_xsim.log"
}
