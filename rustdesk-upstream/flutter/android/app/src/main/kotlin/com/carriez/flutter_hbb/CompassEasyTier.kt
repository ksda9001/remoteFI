package com.carriez.flutter_hbb

import android.content.Context
import android.util.Log
import com.easytier.jni.EasyTierJNI
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object CompassEasyTier {
    private const val TAG = "CompassEasyTier"
    private const val PREFS = "compass_easytier"
    private const val KEY_NETWORK_NAME = "network_name"
    private const val KEY_NETWORK_SECRET = "network_secret"
    private const val KEY_PEERS = "peers"
    private const val KEY_NODE_SUFFIX = "node_suffix"
    private const val INSTANCE_NAME = "compass_mesh"

    const val RECEIVER_VIRTUAL_IP = "10.126.126.1"
    const val RECEIVER_MAPPED_LOOPBACK_IP = "10.126.127.1"
    const val RECEIVER_HOSTNAME = "compass-receiver"
    const val DIRECT_PORT = 21118

    private val lock = Any()
    @Volatile
    private var started = false
    @Volatile
    private var lastError: String? = null

    data class MeshConfig(
        val networkName: String,
        val networkSecret: String,
        val peers: List<String>,
        val usingDefaults: Boolean,
    ) {
        val isConfigured: Boolean
            get() = networkName.isNotBlank() && networkSecret.isNotBlank() && peers.isNotEmpty()
    }

    private fun defaultPeers(): List<String> =
        parsePeers(BuildConfig.COMPASS_EASYTIER_PEERS)

    private fun parsePeers(raw: String): List<String> =
        raw.split(Regex("[\\s,，;；]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun nodeSuffix(context: Context): String {
        val p = prefs(context)
        val existing = p.getString(KEY_NODE_SUFFIX, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(8)
        p.edit().putString(KEY_NODE_SUFFIX, created).apply()
        return created
    }

    fun getConfig(context: Context): MeshConfig {
        val p = prefs(context)
        val savedName = p.getString(KEY_NETWORK_NAME, null)
        val savedSecret = p.getString(KEY_NETWORK_SECRET, null)
        val savedPeers = p.getString(KEY_PEERS, null)

        val name = (savedName ?: BuildConfig.COMPASS_EASYTIER_NETWORK_NAME).trim()
        val secret = (savedSecret ?: BuildConfig.COMPASS_EASYTIER_NETWORK_SECRET).trim()
        val peers = if (savedPeers != null) parsePeers(savedPeers) else defaultPeers()
        val usingDefaults = savedName == null && savedSecret == null && savedPeers == null
        return MeshConfig(name, secret, peers, usingDefaults)
    }

    fun getConfigMap(context: Context): Map<String, Any> {
        val cfg = getConfig(context)
        return mapOf(
            "networkName" to cfg.networkName,
            "networkSecret" to cfg.networkSecret,
            "peers" to cfg.peers.joinToString("\n"),
            "configured" to cfg.isConfigured,
            "usingDefaults" to cfg.usingDefaults,
            "hasBuildDefaults" to (
                BuildConfig.COMPASS_EASYTIER_NETWORK_NAME.isNotBlank() &&
                    BuildConfig.COMPASS_EASYTIER_NETWORK_SECRET.isNotBlank()
                ),
        )
    }

    private fun escapeToml(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun buildToml(context: Context, cfg: MeshConfig): String {
        val isReceiver = BuildConfig.COMPASS_RECEIVER
        val hostname = if (isReceiver) {
            RECEIVER_HOSTNAME
        } else {
            "compass-ctl-${nodeSuffix(context)}"
        }
        val sb = StringBuilder()
        sb.appendLine("instance_name = \"$INSTANCE_NAME\"")
        sb.appendLine("hostname = \"${escapeToml(hostname)}\"")
        if (isReceiver) {
            sb.appendLine("ipv4 = \"$RECEIVER_VIRTUAL_IP/24\"")
            sb.appendLine("dhcp = false")
        } else {
            sb.appendLine("dhcp = true")
        }
        sb.appendLine("listeners = [\"tcp://0.0.0.0:0\", \"udp://0.0.0.0:0\"]")
        sb.appendLine()
        sb.appendLine("[network_identity]")
        sb.appendLine("network_name = \"${escapeToml(cfg.networkName)}\"")
        sb.appendLine("network_secret = \"${escapeToml(cfg.networkSecret)}\"")
        sb.appendLine()
        for (peer in cfg.peers) {
            sb.appendLine("[[peer]]")
            sb.appendLine("uri = \"${escapeToml(peer)}\"")
            sb.appendLine()
        }
        if (isReceiver) {
            sb.appendLine("[[proxy_network]]")
            sb.appendLine("cidr = \"127.0.0.1/32\"")
            sb.appendLine("mapped_cidr = \"$RECEIVER_MAPPED_LOOPBACK_IP/32\"")
            sb.appendLine("allow = [\"tcp\"]")
            sb.appendLine()
        } else {
            sb.appendLine("[[port_forward]]")
            sb.appendLine("bind_addr = \"127.0.0.1:$DIRECT_PORT\"")
            sb.appendLine("dst_addr = \"$RECEIVER_MAPPED_LOOPBACK_IP:$DIRECT_PORT\"")
            sb.appendLine("proto = \"tcp\"")
            sb.appendLine()
        }
        sb.appendLine("[flags]")
        sb.appendLine("no_tun = true")
        sb.appendLine("enable_encryption = true")
        sb.appendLine("disable_p2p = false")
        sb.appendLine("latency_first = true")
        sb.appendLine("multi_thread = true")
        sb.appendLine("bind_device = false")
        return sb.toString()
    }

    fun ensureStarted(context: Context): Map<String, Any> {
        synchronized(lock) {
            val cfg = getConfig(context)
            if (!cfg.isConfigured) {
                lastError = "未配置 EasyTier 网络名称、密钥或节点"
                started = false
                return statusMapLocked(context, cfg)
            }
            if (!started || !isRunningLocked()) {
                startLocked(context, cfg)
            }
            return statusMapLocked(context, cfg)
        }
    }

    fun restart(context: Context): Map<String, Any> {
        synchronized(lock) {
            stopLocked()
            val cfg = getConfig(context)
            if (cfg.isConfigured) {
                startLocked(context, cfg)
            } else {
                lastError = "未配置 EasyTier 网络名称、密钥或节点"
            }
            return statusMapLocked(context, cfg)
        }
    }

    fun saveConfig(
        context: Context,
        networkName: String,
        networkSecret: String,
        peersRaw: String,
    ): Map<String, Any> {
        val cleanedPeers = parsePeers(peersRaw)
        val p = prefs(context).edit()
        p.putString(KEY_NETWORK_NAME, networkName.trim())
        p.putString(KEY_NETWORK_SECRET, networkSecret.trim())
        p.putString(KEY_PEERS, cleanedPeers.joinToString(","))
        p.apply()
        return restart(context)
    }

    fun resetDefaults(context: Context): Map<String, Any> {
        prefs(context).edit()
            .remove(KEY_NETWORK_NAME)
            .remove(KEY_NETWORK_SECRET)
            .remove(KEY_PEERS)
            .apply()
        return restart(context)
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    fun statusMap(context: Context): Map<String, Any> {
        synchronized(lock) {
            return statusMapLocked(context, getConfig(context))
        }
    }

    private fun stopLocked() {
        try {
            EasyTierJNI.deleteNetworkInstance(INSTANCE_NAME)
        } catch (t: Throwable) {
            Log.w(TAG, "deleteNetworkInstance ignored: ${t.message}")
        }
        started = false
    }

    private fun startLocked(context: Context, cfg: MeshConfig) {
        val toml = buildToml(context, cfg)
        try {
            EasyTierJNI.deleteNetworkInstance(INSTANCE_NAME)
        } catch (_: Throwable) {
        }
        try {
            val check = EasyTierJNI.parseConfig(toml)
            if (check != 0) {
                lastError = EasyTierJNI.getLastError() ?: "EasyTier parseConfig failed ($check)"
                Log.e(TAG, "parseConfig failed: $lastError")
                started = false
                return
            }
            val rc = EasyTierJNI.runNetworkInstance(toml)
            if (rc != 0) {
                lastError = EasyTierJNI.getLastError() ?: "EasyTier runNetworkInstance failed ($rc)"
                Log.e(TAG, "runNetworkInstance failed: $lastError")
                started = false
                return
            }
            lastError = null
            started = true
            Log.i(
                TAG,
                "EasyTier started role=${if (BuildConfig.COMPASS_RECEIVER) "receiver" else "controller"} peers=${cfg.peers.size}"
            )
        } catch (t: Throwable) {
            lastError = t.message ?: t.toString()
            started = false
            Log.e(TAG, "Failed to start EasyTier", t)
        }
    }

    private fun isRunningLocked(): Boolean {
        return try {
            val raw = EasyTierJNI.collectNetworkInfos(8) ?: return false
            val root = JSONObject(raw)
            val inst = root.optJSONObject("map")?.optJSONObject(INSTANCE_NAME) ?: return false
            inst.optBoolean("running", false)
        } catch (_: Throwable) {
            false
        }
    }

    private fun ipv4IntToString(addr: Long): String {
        val b1 = (addr ushr 24) and 0xff
        val b2 = (addr ushr 16) and 0xff
        val b3 = (addr ushr 8) and 0xff
        val b4 = addr and 0xff
        return "$b1.$b2.$b3.$b4"
    }

    private fun extractIpv4(obj: JSONObject?): String {
        if (obj == null) return ""
        val addrObj = obj.optJSONObject("address")
        if (addrObj != null && addrObj.has("addr")) {
            val n = addrObj.optLong("addr", 0L)
            if (n != 0L) return ipv4IntToString(n)
        }
        val str = obj.optString("addr", "")
        if (str.isNotBlank()) return str
        return ""
    }

    private fun statusMapLocked(context: Context, cfg: MeshConfig): Map<String, Any> {
        var running = false
        var localIp = if (BuildConfig.COMPASS_RECEIVER) RECEIVER_VIRTUAL_IP else ""
        var receiverOnline = BuildConfig.COMPASS_RECEIVER
        var peerCount = 0
        var routeMode = "disconnected"
        var err = lastError ?: ""

        try {
            val raw = EasyTierJNI.collectNetworkInfos(8)
            if (!raw.isNullOrBlank()) {
                val root = JSONObject(raw)
                val inst = root.optJSONObject("map")?.optJSONObject(INSTANCE_NAME)
                if (inst != null) {
                    running = inst.optBoolean("running", false)
                    val instErr = inst.optString("error_msg", "")
                    if (instErr.isNotBlank() && instErr != "null") {
                        err = instErr
                    }
                    val myInfo = inst.optJSONObject("my_node_info")
                    val parsedLocal = extractIpv4(myInfo?.optJSONObject("virtual_ipv4"))
                    if (parsedLocal.isNotBlank()) {
                        localIp = parsedLocal
                    }
                    val routes = inst.optJSONArray("routes") ?: JSONArray()
                    peerCount = routes.length()
                    if (BuildConfig.COMPASS_RECEIVER) {
                        receiverOnline = running
                        routeMode = if (running) {
                            if (peerCount > 0) "ready ($peerCount peers)" else "listening"
                        } else {
                            "stopped"
                        }
                    } else {
                        for (i in 0 until routes.length()) {
                            val r = routes.optJSONObject(i) ?: continue
                            val host = r.optString("hostname", "")
                            val rIp = extractIpv4(r.optJSONObject("ipv4_addr"))
                            val cidrs = r.optJSONArray("proxy_cidrs")
                            var hasMapped = false
                            if (cidrs != null) {
                                for (j in 0 until cidrs.length()) {
                                    if (cidrs.optString(j, "").startsWith(RECEIVER_MAPPED_LOOPBACK_IP)) {
                                        hasMapped = true
                                        break
                                    }
                                }
                            }
                            if (host == RECEIVER_HOSTNAME || rIp == RECEIVER_VIRTUAL_IP || hasMapped) {
                                receiverOnline = true
                                val cost = r.optInt("cost", 2)
                                routeMode = if (cost <= 1) "p2p" else "relay"
                                break
                            }
                        }
                        if (!receiverOnline && running) {
                            routeMode = "searching"
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (err.isBlank()) err = t.message ?: t.toString()
        }

        return mapOf(
            "running" to running,
            "configured" to cfg.isConfigured,
            "receiverOnline" to receiverOnline,
            "localVirtualIp" to localIp,
            "peerCount" to peerCount,
            "routeMode" to routeMode,
            "error" to err,
        )
    }
}
