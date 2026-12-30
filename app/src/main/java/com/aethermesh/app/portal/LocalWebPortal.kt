package com.aethermesh.app.portal

import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.MeshMessageType
import com.aethermesh.app.routing.AetherMeshRouter
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class LocalWebPortal(
    private val router: AetherMeshRouter,
    private val port: Int = DEFAULT_PORT
) : NanoHTTPD("0.0.0.0", port) {

    companion object {
        const val DEFAULT_PORT = 8080
        const val DEFAULT_HOTSPOT_URL = "http://192.168.43.1:$DEFAULT_PORT"
        private const val SEND_COOLDOWN_MS = 1_200L
        private const val MAX_POST_BODY_BYTES = 2_048
        private const val MAX_TRACKED_IPS = 64
        private const val TOKEN_HEADER = "X-Aether-Token"

        fun generateSessionToken(rng: SecureRandom = SecureRandom()): String {
            val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            return buildString(8) {
                repeat(8) { append(alphabet[rng.nextInt(alphabet.length)]) }
            }
        }
    }

    private val random = SecureRandom()
    @Volatile
    var sessionToken: String = generateSessionToken(random)
        private set

    private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    private val lastSendByIp = ConcurrentHashMap<String, Long>()

    fun rotateSessionToken(): String {
        val next = generateSessionToken(random)
        sessionToken = next
        return next
    }

    fun getAccessibleUrl(): String = "http://${detectLocalIpv4() ?: "192.168.43.1"}:$port/?t=$sessionToken"

    private fun detectLocalIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var candidate: String? = null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") || ip.startsWith("192.168.")) return ip
                        candidate = ip
                    }
                }
            }
            candidate
        }.getOrNull()
    }

    internal fun isAuthorizedToken(candidate: String?): Boolean {
        val clean = candidate?.trim()?.uppercase(Locale.US) ?: return false
        if (clean.length != sessionToken.length) return false
        return MessageDigest.isEqual(
            clean.toByteArray(Charsets.UTF_8),
            sessionToken.toByteArray(Charsets.UTF_8)
        )
    }

    private fun applySecurityHeaders(response: Response, allowInlineScript: Boolean = false): Response {
        val csp = if (allowInlineScript) {
            "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'"
        } else {
            "default-src 'none'; frame-ancestors 'none'"
        }
        response.addHeader("Content-Security-Policy", csp)
        response.addHeader("X-Content-Type-Options", "nosniff")
        response.addHeader("X-Frame-Options", "DENY")
        response.addHeader("Referrer-Policy", "no-referrer")
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        return when {
            uri == "/" || uri == "/index.html" -> {
                val urlToken = session.parms["t"]
                val prefilledToken = if (isAuthorizedToken(urlToken)) sessionToken else ""
                applySecurityHeaders(
                    newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", buildPortalHtml(prefilledToken)),
                    allowInlineScript = true
                )
            }
            uri == "/api/messages" && session.method == Method.GET -> {
                val hdrToken = session.headers[TOKEN_HEADER.lowercase(Locale.US)] ?: session.parms["t"]
                if (!isAuthorizedToken(hdrToken)) {
                    return applySecurityHeaders(
                        newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json", """{"ok":false,"err":"token_required"}""")
                    )
                }
                applySecurityHeaders(
                    newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", buildMessagesJson())
                )
            }
            uri == "/api/send" && session.method == Method.POST -> handleSendPost(session)
            else -> applySecurityHeaders(newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "AetherMesh Portal: 404"))
        }
    }

    private fun handleSendPost(session: IHTTPSession): Response {
        val contentLength = session.headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength > MAX_POST_BODY_BYTES) {
            return applySecurityHeaders(
                newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"ok":false,"err":"payload_too_large"}""")
            )
        }

        val clientIp = session.remoteIpAddress ?: "local"
        val now = System.currentTimeMillis()
        if (lastSendByIp.size >= MAX_TRACKED_IPS) {
            lastSendByIp.entries.removeIf { now - it.value > 60_000L }
        }
        val last = lastSendByIp[clientIp] ?: 0L
        if (now - last < SEND_COOLDOWN_MS) {
            return applySecurityHeaders(
                newFixedLengthResponse(Response.Status.TOO_MANY_REQUESTS, "application/json", """{"ok":false,"err":"rate_limit"}""")
            )
        }
        return runCatching {
            val bodyMap = HashMap<String, String>()
            session.parseBody(bodyMap)
            val rawPost = bodyMap["postData"].orEmpty()
            if (rawPost.length > MAX_POST_BODY_BYTES) {
                return applySecurityHeaders(
                    newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"ok":false,"err":"payload_too_large"}""")
                )
            }
            val json = JSONObject(rawPost.ifEmpty { "{}" })
            val providedToken = session.headers[TOKEN_HEADER.lowercase(Locale.US)]
                ?: json.optString("token", "")
            if (!isAuthorizedToken(providedToken)) {
                return applySecurityHeaders(
                    newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json", """{"ok":false,"err":"invalid_token"}""")
                )
            }
            val sender = json.optString("sender", "iPhone-Guest").trim()
            val text = json.optString("text", "").trim()
            if (text.isNotEmpty()) {
                lastSendByIp[clientIp] = now
                router.submitFromWebPortal(sender, text)
                applySecurityHeaders(newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}"""))
            } else {
                applySecurityHeaders(newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"ok":false}"""))
            }
        }.getOrElse {
            applySecurityHeaders(newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", """{"ok":false}"""))
        }
    }

    private fun buildMessagesJson(): String {
        val arr = JSONArray()
        val fmt = timeFormat.get() ?: SimpleDateFormat("HH:mm", Locale.getDefault())
        router.messages.value
            .filter { msg ->
                msg.type != MeshMessageType.SYSTEM &&
                    msg.destinationId == AetherPacket.BROADCAST_ID &&
                    (msg.type == MeshMessageType.SOS || msg.channelHash == AetherCrypto.PUBLIC_CHANNEL_HASH)
            }
            .takeLast(80)
            .forEach { msg ->
                arr.put(
                    JSONObject().apply {
                        put("id", msg.id)
                        put("sender", msg.senderAlias)
                        put("text", msg.text)
                        put("type", msg.type.name)
                        put("out", msg.isOutgoing)
                        put("via", msg.transport.badgeLabel)
                        put("hops", if (msg.hopCount == 0) "P2P directo" else "${msg.hopCount} hops")
                        put("time", fmt.format(Date(msg.timestampMs)))
                        if (msg.latitude != null && msg.longitude != null) {
                            put("lat", msg.latitude)
                            put("lon", msg.longitude)
                        }
                    }
                )
            }
        return JSONObject().apply {
            put("node", router.nodeAlias)
            put("peers", router.neighbors.value.size)
            put("phy", router.currentPhyMode.label)
            put("bridge", router.isBridgeRelayEnabled)
            put("relayMode", router.relayMode.label)
            put("messages", arr)
        }.toString()
    }

    private fun buildPortalHtml(prefilledToken: String): String {
        val escapedToken = JSONObject.quote(prefilledToken)
        return """
<!DOCTYPE html>
<html lang="es">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<title>AetherMesh Web Portal</title>
<style>
  :root{--bg:#060A10;--surface:#0D131D;--card:#141D2B;--border:#1F2F45;--cyan:#00E5FF;--green:#00E676;--red:#FF1744;--text:#EAF2FF;--muted:#7F93AD;}
  *{box-sizing:border-box;margin:0;padding:0}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;display:flex;flex-direction:column;height:100dvh;overflow:hidden}
  header{padding:12px 16px;background:var(--surface);border-bottom:1px solid var(--border);display:flex;align-items:center;justify-content:space-between;gap:10px}
  .brand strong{font-size:16px;color:var(--cyan);display:block;letter-spacing:.4px}
  .brand span{font-size:11px;color:var(--muted)}
  .pill{padding:4px 10px;border-radius:999px;font-size:11px;font-weight:600;border:1px solid var(--green);color:var(--green);background:rgba(0,230,118,.12);white-space:nowrap}
  #auth{padding:10px 14px;background:var(--surface);border-bottom:1px solid var(--border);display:flex;gap:8px;align-items:center}
  #auth.hidden{display:none}
  #feed{flex:1;overflow-y:auto;padding:14px;display:flex;flex-direction:column;gap:10px}
  .msg{max-width:82%;padding:10px 12px;border-radius:14px;background:var(--card);border:1px solid var(--border);align-self:flex-start}
  .msg.out{align-self:flex-end;border-color:rgba(0,229,255,.45);background:#0A2735}
  .msg.sos{border-color:var(--red);background:rgba(255,23,68,.16)}
  .meta{font-size:11px;color:var(--cyan);margin-bottom:4px;font-weight:600}
  .body{font-size:14px;line-height:1.4;word-wrap:break-word}
  .foot{margin-top:5px;font-size:10px;color:var(--muted)}
  footer{padding:10px 12px;background:var(--surface);border-top:1px solid var(--border)}
  .row{display:flex;gap:8px}
  input{background:var(--card);color:var(--text);border:1px solid var(--border);border-radius:10px;padding:10px 12px;font-size:14px;outline:none}
  input:focus{border-color:var(--cyan)}
  #name{width:116px}#txt{flex:1}#tok{flex:1;text-transform:uppercase}
  button{background:var(--cyan);color:#041017;border:none;border-radius:10px;padding:10px 16px;font-weight:700;font-size:14px}
</style>
</head>
<body>
<header>
  <div class="brand"><strong>AetherMesh</strong><span id="status">Portal Web Local · Sin internet</span></div>
  <div class="pill" id="peers">0 Peers</div>
</header>
<div id="auth">
  <input id="tok" placeholder="PIN de sesión (8 caracteres)" maxlength="12">
  <button id="unlock">Conectar</button>
</div>
<main id="feed"></main>
<footer><div class="row">
  <input id="name" placeholder="Alias" value="iPhone-Guest" maxlength="20">
  <input id="txt" placeholder="Mensaje al canal Público…" maxlength="400">
  <button id="send">Enviar</button>
</div></footer>
<script>
let activeToken=$escapedToken;
const authBox=document.getElementById('auth'),tokEl=document.getElementById('tok'),feed=document.getElementById('feed'),statusEl=document.getElementById('status'),peersEl=document.getElementById('peers'),nameEl=document.getElementById('name'),txtEl=document.getElementById('txt');
let lastSig='';
if(activeToken){authBox.classList.add('hidden');}
function render(d){
  statusEl.textContent=d.node+' · '+d.phy+(d.bridge?' · Puente ON':'');
  peersEl.textContent=d.peers+' Peers';
  const sig=d.messages.map(m=>m.id).join('|');
  if(sig===lastSig)return;lastSig=sig;feed.textContent='';
  d.messages.forEach(m=>{
    const c=document.createElement('div');c.className='msg'+(m.out?' out':'')+(m.type==='SOS'?' sos':'');
    const meta=document.createElement('div');meta.className='meta';meta.textContent=m.sender+(m.type==='SOS'?' · SOS':'');
    const body=document.createElement('div');body.className='body';body.textContent=m.text+(m.lat!=null?' ('+m.lat.toFixed(5)+', '+m.lon.toFixed(5)+')':'');
    const foot=document.createElement('div');foot.className='foot';foot.textContent=m.via+' · '+m.hops+' · '+m.time;
    c.appendChild(meta);c.appendChild(body);c.appendChild(foot);feed.appendChild(c);
  });
  feed.scrollTop=feed.scrollHeight;
}
async function poll(){if(!activeToken)return;try{const r=await fetch('/api/messages',{cache:'no-store',headers:{'X-Aether-Token':activeToken}});if(r.status===403){authBox.classList.remove('hidden');return;}if(r.ok){authBox.classList.add('hidden');render(await r.json());}}catch(_){}}
async function send(){if(!activeToken){authBox.classList.remove('hidden');return;}const t=txtEl.value.trim();if(!t)return;txtEl.value='';await fetch('/api/send',{method:'POST',headers:{'Content-Type':'application/json','X-Aether-Token':activeToken},body:JSON.stringify({sender:nameEl.value.trim()||'Web-Guest',text:t,token:activeToken})});poll();}
document.getElementById('unlock').addEventListener('click',()=>{activeToken=tokEl.value.trim().toUpperCase();poll();});
document.getElementById('send').addEventListener('click',send);
txtEl.addEventListener('keydown',e=>{if(e.key==='Enter')send();});
poll();setInterval(poll,1600);
</script>
</body></html>
        """.trimIndent()
    }
}
