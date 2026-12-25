package app.still.music

import org.json.JSONObject
import java.util.UUID

/** An edit of the upcoming songs only. Null after means immediately after the current song.
 * For an insertion the edit ID is also the new entry ID, so a second drag needn't wait for a reply. */
data class QueueEdit(
    val op: String,
    val entry: String? = null,
    val after: String? = null,
    val id: String? = null,
    val editId: String = UUID.randomUUID().toString(),
) {
    fun command() = JSONObject().put("action", "queue").put("editId", editId).put("op", op)
        .put("entry", entry).put("id", id).apply { if (op == "move") put("after", after ?: JSONObject.NULL) }

    companion object {
        fun read(d: JSONObject) = QueueEdit(d.getString("op"), d.optString("entry").ifBlank { null },
            if (d.isNull("after")) null else d.getString("after"), d.optString("id").ifBlank { null }, d.getString("editId"))
    }
}

/** Project unanswered edits onto the last actual report. Position ticks may carry an old queue,
 * and a full report may already include an insertion whose receipt is still on the way. */
internal fun ConnectQueue.upcoming(owner: Device, edits: List<QueueEdit>): List<QueueEntry> {
    fun row(i: Int) = QueueEntry(ids[i], -1, false, entryIds?.get(i), owner)
    // Ordinary clock reports only need enough rows for the player, even for a very long list.
    val end = if (edits.isEmpty()) minOf(ids.size, qi + 501) else ids.size
    val rows = (qi + 1 until end).mapTo(ArrayList(), ::row)
    var boundary = (autoFrom ?: ids.size) - qi - 1
    for (edit in edits) {
        when (edit.op) {
            "add", "playNext" -> {
                if (entryIds?.contains(edit.editId) == true) continue
                val at = if (edit.op == "playNext") 0 else boundary.coerceIn(0, rows.size)
                rows.add(at, QueueEntry(edit.id!!, -1, false, edit.editId, owner))
                boundary++
            }
            "move", "remove" -> {
                val from = rows.indexOfFirst { it.entryId == edit.entry }
                if (from < 0) continue
                // The row immediately above the drop may have started playing during the drag.
                val anchor = if (edit.after == null || edit.after == entryIds?.get(qi)) -1
                    else rows.indexOfFirst { it.entryId == edit.after }.takeIf { it >= 0 } ?: continue
                val moved = rows.removeAt(from)
                if (from < boundary) boundary--
                if (edit.op == "move") {
                    val to = if (from < anchor) anchor else anchor + 1
                    rows.add(to, moved)
                    if (to <= boundary) boundary++
                }
            }
        }
    }
    // Repeat previews belong to the previous part of the list. Never edit playback history.
    if (repeat) for (i in 0 until qi) {
        if (rows.size >= 500) break
        rows.add(row(i))
    }
    return rows.take(500)
}
