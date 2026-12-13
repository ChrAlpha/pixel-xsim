package dev.chralpha.pixelxsim.core.model

data class ConnectivitySnapshot(
    val defaultNetwork: String?,
    val vpns: List<VpnNetworkInfo>,
)

fun parseIwlanDump(dump: String): Map<Int, IwlanSubState> {
    val result = linkedMapOf<Int, IwlanSubState>()
    for (section in dump.split("---- IwlanDataServiceProvider[").drop(1)) {
        val id =
            Regex("subID:\\s*(-?\\d+)")
                .find(section)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull() ?: continue

        fun boolean(label: String): Boolean = Regex("${Regex.escape(label)}:\\s*true\\b").containsMatchIn(section)
        result[id] =
            IwlanSubState(
                id,
                boolean("isNetworkConnected"),
                boolean("Has ePDG connected for normal session"),
                Regex("mIkeSessionNetwork:\\s*(\\S+)").find(section)?.groupValues?.get(1),
            )
    }
    return result
}

fun parseConnectivityDump(
    dump: String,
    uidToPackage: (Int) -> String?,
): ConnectivitySnapshot {
    val default = Regex("Active default network:\\s*(\\S+)").find(dump)?.groupValues?.get(1)
    val vpns =
        dump
            .lineSequence()
            .filter {
                "NetworkAgentInfo{" in it && Regex("Transports:\\s*[A-Z|]*VPN\\b").containsMatchIn(it)
            }.mapNotNull { line ->
                val owner =
                    Regex("OwnerUid:\\s*(\\d+)")
                        .find(line)
                        ?.groupValues
                        ?.get(1)
                        ?.toIntOrNull()
                        ?: return@mapNotNull null
                val ranges =
                    Regex("Uids:\\s*<\\{([^}]*)\\}>")
                        .find(line)
                        ?.groupValues
                        ?.get(1)
                        .orEmpty()
                val singleUid =
                    Regex("(?:^|\\s)Uid:\\s*(\\d+)")
                        .find(line)
                        ?.groupValues
                        ?.get(1)
                        ?.toLongOrNull()
                val covers =
                    singleUid == 1000L ||
                        ranges.split(',').any { entry ->
                            val parts = entry.trim().split('-')
                            val start = parts.firstOrNull()?.trim()?.toLongOrNull()
                            val end = if (parts.size == 1) start else parts.getOrNull(1)?.trim()?.toLongOrNull()
                            start != null && end != null && 1000L in start..end
                        }
                VpnNetworkInfo(owner, uidToPackage(owner).orEmpty(), covers)
            }.toList()
    return ConnectivitySnapshot(default, vpns)
}
