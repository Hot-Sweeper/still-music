package app.still.music

import org.json.JSONObject

/** Home time of the first frame of the overlap, and the song second due then.
 * The handshake lives only on the transfer and its claim, never in the queue. */
internal data class FadePlan(val id: String, val from: String, val run: String, val at: Long, val pos: Double) {
    fun matches(device: Device) = from == device.id && run == device.run

    fun json() = JSONObject().put("id", id).put("from", from).put("run", run).put("at", at).put("pos", pos)

    companion object {
        fun read(message: JSONObject): FadePlan? {
            val h = message.optJSONObject("handoff") ?: return null
            return FadePlan(h.optString("id"), h.optString("from"), h.optString("run"), h.optLong("at"), h.optDouble("pos"))
                .takeIf { it.id.isNotBlank() && it.from.isNotBlank() && it.pos.isFinite() && it.pos >= 0 && it.at > 0 }
        }
    }
}

internal class Preparation(val from: Device, val track: String, val id: String) {
    var claim: FadePlan? = null

    fun plan(now: Long, pos: Double, rate: Double, ahead: Long) =
        FadePlan(id, from.id, from.run, now + ahead, Math.round(pos * 1000 + rate * ahead) / 1000.0)
}
