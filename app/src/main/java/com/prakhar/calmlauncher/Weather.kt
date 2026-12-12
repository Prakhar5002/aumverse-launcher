package com.prakhar.calmlauncher

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Open-Meteo (free, no key, no account). Only called for the two weather clock styles,
 * at most once an hour, and only while the home screen is visible. Runs on a background thread.
 */
object Weather {
    data class Place(val name: String, val lat: Double, val lon: Double)
    data class Now(val tempC: Int, val code: Int, val isDay: Boolean)

    fun geocode(query: String): Place? {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val o = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=$q"))
        val r = o.optJSONArray("results")?.optJSONObject(0) ?: return null
        return Place(r.getString("name"), r.getDouble("latitude"), r.getDouble("longitude"))
    }

    fun current(lat: Double, lon: Double): Now {
        val o = JSONObject(
            get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day"),
        ).getJSONObject("current")
        return Now(Math.round(o.getDouble("temperature_2m")).toInt(), o.getInt("weather_code"), o.optInt("is_day", 1) == 1)
    }

    /** WMO weather code → icon. */
    fun kind(code: Int, isDay: Boolean): WeatherIconView.Kind = when (code) {
        0, 1 -> if (isDay) WeatherIconView.Kind.SUN else WeatherIconView.Kind.MOON
        2 -> if (isDay) WeatherIconView.Kind.PARTLY else WeatherIconView.Kind.CLOUD
        3 -> WeatherIconView.Kind.CLOUD
        45, 48 -> WeatherIconView.Kind.FOG
        in 51..67, in 80..82 -> WeatherIconView.Kind.RAIN
        in 71..77, 85, 86 -> WeatherIconView.Kind.SNOW
        in 95..99 -> WeatherIconView.Kind.STORM
        else -> WeatherIconView.Kind.CLOUD
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }
}
