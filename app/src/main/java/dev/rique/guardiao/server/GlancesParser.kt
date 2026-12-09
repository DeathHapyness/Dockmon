package dev.rique.guardiao.server

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

object GlancesParser {
    fun containers(json: String): List<ContainerInfo>? = array(json) { o ->
        ContainerInfo(
            o.getString("name"),
            o.optString("status", ""),
            o.optNumber("cpu_percent") ?: 0.0,
            o.optNumber("memory_usage")?.toLong() ?: 0L,
            if (o.isNull("uptime")) "" else o.optString("uptime", ""),
        )
    }

    fun mem(json: String): Double? = try {
        JSONObject(json).getDouble("percent")
    } catch (e: JSONException) {
        null
    }

    fun uptime(json: String): String? = try {
        when (val v = JSONTokener(json).nextValue()) {
            is String -> v
            is JSONObject -> if (v.has("seconds")) formatUptime(v.getLong("seconds")) else null
            else -> null
        }
    } catch (e: JSONException) {
        null
    }

    private fun formatUptime(total: Long): String {
        val days = total / 86400
        val h = total % 86400 / 3600
        val m = total % 3600 / 60
        val s = total % 60
        val clock = "%d:%02d:%02d".format(h, m, s)
        return when (days) {
            0L -> clock
            1L -> "1 day, $clock"
            else -> "$days days, $clock"
        }
    }

    fun cpu(json: String): Double? = try {
        JSONObject(json).getDouble("total")
    } catch (e: JSONException) {
        null
    }

    fun fs(json: String): List<FsInfo>? = array(json) { o ->
        FsInfo(o.getString("mnt_point"), o.getDouble("percent"))
    }

    fun sensors(json: String): List<SensorInfo>? = array(json) { o ->
        if (!o.optString("type").startsWith("temperature") || o.optString("unit") != "C") null
        else SensorInfo(o.getString("label"), o.getDouble("value"), o.optNumber("warning"), o.optNumber("critical"))
    }

    private fun JSONObject.optNumber(key: String): Double? =
        if (isNull(key) || !has(key)) null else optDouble(key).takeUnless { it.isNaN() }

    private fun <T> array(json: String, map: (JSONObject) -> T?): List<T>? = try {
        val root = JSONTokener(json).nextValue()
        val a = when (root) {
            is JSONArray -> root
            is JSONObject -> root.getJSONArray("data")
            else -> throw JSONException("not a list")
        }
        (0 until a.length()).mapNotNull { map(a.getJSONObject(it)) }
    } catch (e: JSONException) {
        null
    }
}
