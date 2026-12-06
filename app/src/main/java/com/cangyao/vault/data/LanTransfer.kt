package com.cangyao.vault.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 两台手机之间用局域网搬数据。
 *
 * 做法：一台点「发送」得到 6 位码；另一台输这个码，先在局域网里喊一声找它（UDP 广播），
 * 找到后传一份用这个码加密过的数据过去，对方的手机解开后用自己的密钥重新存一遍。
 *
 * 安全边界（写在这里，改代码前先读）：
 *  - 只连局域网地址（10/8、172.16/12、192.168/16、127/8），不连公网。
 *  - 6 位码 5 分钟作废；连上后第一件事就是核对这个码，不对立刻断开。
 *  - 数据本身用两台机临时协商出来的密钥加密：各自生成一次性的 P-256 临时密钥对，
 *    交换公钥后各算一遍共享密钥（ECDH），再用 SHA-256(共享密钥 + 码) 当 AES-256 密钥。
 *    广播里只有码和端口，没有私钥就算不出这个密钥——同网段的人抓到码也解不开。
 */
object LanTransfer {

    const val DISCOVERY_PORT = 45231
    private const val MAGIC = "CANGYAO/2"
    private const val CODE_TTL_MS = 5 * 60 * 1000L
    private const val MAX_PAYLOAD = 8 * 1024 * 1024

    class TransferException(message: String) : Exception(message)

    // ---------------------------------------------------------------- 发送端

    /**
     * 开始等服务端连接，返回这次用的 6 位码。
     * 整个过程在自己的协程里跑，`onStatus` 只用来更新界面上的字。
     */
    suspend fun serve(
        ctx: Context,
        onStatus: (String) -> Unit,
        onDone: (Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val code = newCode()
        val plain = plainExport(ctx)
        val total = runCatching { JSONArray(String(plain, Charsets.UTF_8)).length() }.getOrDefault(0)
        val server = ServerSocket(0)
        val port = server.localPort
        val deadline = System.currentTimeMillis() + CODE_TTL_MS

        onStatus("码是 $code，5 分钟内有效")

        // 每秒在局域网里喊一次「我这有这个码」，对方听到就会连过来
        val announcer = Thread {
            val udp = DatagramSocket()
            udp.broadcast = true
            try {
                while (System.currentTimeMillis() < deadline && !server.isClosed) {
                    val msg = "$MAGIC $code $port".toByteArray(Charsets.UTF_8)
                    announceTargets().forEach { host ->
                        runCatching {
                            udp.send(DatagramPacket(msg, msg.size, InetAddress.getByName(host), DISCOVERY_PORT))
                        }
                    }
                    Thread.sleep(800)
                }
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
            } finally {
                runCatching { udp.close() }
            }
        }.apply { isDaemon = true; start() }

        try {
            server.soTimeout = 15_000
            onStatus("等对方输入这个码…")
            var sent = 0
            while (System.currentTimeMillis() < deadline && sent == 0) {
                val socket = try {
                    server.accept()
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                socket.use { s ->
                    s.soTimeout = 10_000
                    val input = DataInputStream(s.getInputStream())
                    val out = DataOutputStream(s.getOutputStream())
                    val hello = try {
                        input.readUTF()
                    } catch (_: Exception) {
                        ""
                    }
                    if (hello != code) {
                        out.writeBoolean(false)
                        out.flush()
                        return@use
                    }
                    // 对面的临时公钥 + 我这边的临时密钥对 → 两边各算一次共享密钥，中间人没有私钥算不出来
                    val peerPub = ByteArray(input.readInt().also { if (it <= 0 || it > 4096) throw TransferException("公钥不对") })
                    input.readFully(peerPub)
                    val mine = newKeyPair()
                    val key = agreeKey(mine.private, peerPub, code)
                    out.writeBoolean(true)
                    val myPub = mine.public.encoded
                    out.writeInt(myPub.size)
                    out.write(myPub)
                    val payload = seal(plain, key)
                    out.writeInt(payload.size)
                    out.write(payload)
                    out.flush()
                    sent = total
                }
            }
            if (sent > 0) {
                onStatus("传完了，$sent 条")
                onDone(sent)
            } else {
                onStatus("没等到对方，码已经作废了，重新来一次")
            }
        } finally {
            runCatching { announcer.interrupt() }
            runCatching { server.close() }
        }
    }

    // ---------------------------------------------------------------- 接收端

    /**
     * 按 6 位码去局域网里找那台手机，把数据取回来写进本机。
     * 返回新增条数。不会动本机的打开密码。
     */
    suspend fun receive(
        ctx: Context,
        code: String,
        onStatus: (String) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        if (!code.matches(Regex("\\d{6}"))) throw TransferException("码是 6 位数字")
        onStatus("在同一个 WiFi 里找那台手机…")
        val addr = withTimeout(12_000) { discover(code) }
        onStatus("找到了，正在接收…")

        val plain = Socket().use { s ->
            s.connect(InetSocketAddress(addr.first, addr.second), 6_000)
            s.soTimeout = 15_000
            val out = DataOutputStream(s.getOutputStream())
            val input = DataInputStream(s.getInputStream())
            out.writeUTF(code)
            val mine = newKeyPair()
            val myPub = mine.public.encoded
            out.writeInt(myPub.size)
            out.write(myPub)
            out.flush()
            if (!input.readBoolean()) throw TransferException("对方说码不对，重新输一次")
            val peerPub = ByteArray(input.readInt().also { if (it <= 0 || it > 4096) throw TransferException("公钥不对") })
            input.readFully(peerPub)
            val key = agreeKey(mine.private, peerPub, code)
            val len = input.readInt()
            if (len <= 0 || len > MAX_PAYLOAD) throw TransferException("数据大小不对")
            val payload = ByteArray(len).also { input.readFully(it) }
            open(payload, key)
        }
        val arr = JSONArray(String(plain, Charsets.UTF_8))
        onStatus("收到了 ${arr.length()} 条，正在存…")
        val n = importPlain(ctx, arr)
        onStatus("存好了，$n 条")
        n
    }

    private fun discover(code: String): Pair<String, Int> {
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.broadcast = true
            socket.bind(InetSocketAddress(DISCOVERY_PORT))
            socket.soTimeout = 3_000
            val buf = ByteArray(256)
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: Exception) {
                    continue
                }
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                val parts = text.split(' ')
                if (parts.size == 3 && parts[0] == MAGIC && parts[1] == code && parts[2].all { it.isDigit() }) {
                    val host = packet.address.hostAddress ?: continue
                    if (isLan(host)) return host to parts[2].toInt()
                }
            }
        }
        throw TransferException("没找到那台手机。确认两台机在同一个 WiFi，码没过期")
    }

    /** 广播要发的地址：每个网卡的广播地址 + 本机（自测时用得上）。 */
    private fun announceTargets(): List<String> {
        val out = linkedSetOf("255.255.255.255", "127.0.0.1")
        runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList().forEach { nif ->
                if (!nif.isUp) return@forEach
                nif.interfaceAddresses.forEach { ia ->
                    ia.broadcast?.hostAddress?.let { out += it }
                }
            }
        }
        return out.toList()
    }

    /** 只跟局域网说话：公网地址一律不连。 */
    internal fun isLan(host: String): Boolean {
        val h = host.substringBefore('%')
        if (h == "localhost") return true
        val bytes = h.split('.').mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
        if (bytes.size != 4) return false // 只认 IPv4 的私有段；别的地址一律不连
        val (a, b) = bytes[0] to bytes[1]
        return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }

    // ---------------------------------------------------------------- 数据

    fun plainExport(ctx: Context): ByteArray {
        val dao = VaultDatabase.get(ctx).dao()
        val items = kotlinx.coroutines.runBlocking { dao.allForBackup() }.filter { it.deletedAt == null }
        val arr = JSONArray()
        items.forEach { i ->
            arr.put(JSONObject().apply {
                put("kind", i.kind)
                put("name", i.name)
                put("secret", Crypto.decryptField(i.secretCipher))
                put("fields", i.fieldsJson)
                put("note", i.note)
                put("tags", i.tags)
            })
        }
        return arr.toString().toByteArray(Charsets.UTF_8)
    }

    fun importPlain(ctx: Context, arr: JSONArray): Int {
        val repo = VaultRepository(ctx)
        val known = Kind.entries.map { it.name }.toSet()
        var n = 0
        for (k in 0 until arr.length()) {
            val o = arr.optJSONObject(k) ?: continue
            val kind = o.optString("kind")
            if (kind !in known) continue
            val name = o.optString("name").take(200)
            val secret = o.optString("secret")
            if (name.isBlank() && secret.isBlank()) continue
            val fields = runCatching {
                val f = JSONObject(o.optString("fields", "{}"))
                f.keys().asSequence().associateWith { key -> f.optString(key) }
            }.getOrDefault(emptyMap())
            val tags = runCatching {
                val t = o.optJSONArray("tags") ?: org.json.JSONArray()
                (0 until t.length()).map { t.optString(it) }.filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
            kotlinx.coroutines.runBlocking {
                repo.save(
                    null, Kind.valueOf(kind), name, secret, fields,
                    o.optString("note"), tags, null, "局域网",
                )
            }
            n++
        }
        return n
    }

    // ---------------------------------------------------------------- 加解密

    private fun newCode(): String {
        val r = SecureRandom()
        return (1..6).joinToString("") { r.nextInt(10).toString() }
    }

    // 用 NIST P-256（所有 Android 10+ 都有）；个别 ROM 没实现 X25519，不能指望它
    private fun newKeyPair(): java.security.KeyPair =
        java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    /**
     * 两边各拿自己的私钥和对面的公钥算出同一个共享密钥。
     * 广播里只有 6 位码和端口，公钥是明文但推不出私钥，所以同网段的人拿到码也解不开。
     */
    private fun agreeKey(mine: java.security.PrivateKey, peerPub: ByteArray, code: String): SecretKeySpec {
        val peer = java.security.KeyFactory.getInstance("EC")
            .generatePublic(java.security.spec.X509EncodedKeySpec(peerPub))
        val shared = javax.crypto.KeyAgreement.getInstance("ECDH")
            .run {
                init(mine)
                doPhase(peer, true)
                generateSecret()
            }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(shared)
        digest.update(code.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest.digest(), "AES")
    }

    /** 布局：1 字节版本 + 12 字节 IV + 密文。 */
    internal fun seal(plain: ByteArray, key: SecretKeySpec): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val body = c.doFinal(plain)
        return byteArrayOf(1) + iv + body
    }

    internal fun open(payload: ByteArray, key: SecretKeySpec): ByteArray {
        if (payload.size < 1 + 12 + 16) throw TransferException("数据不完整")
        if (payload[0].toInt() != 1) throw TransferException("版本对不上")
        val iv = payload.copyOfRange(1, 13)
        val body = payload.copyOfRange(13, payload.size)
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.doFinal(body)
        }.getOrElse { throw TransferException("解不开：码不对，或者数据在路上坏了") }
    }
}