package com.vicemaps.vicenav.map

import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads MapLibre style JSON files from the APK assets and validates the basics before the JSON
 * reaches the native style parser.
 */
class StyleLoader(private val assets: AssetManager) {
    private val json = Json { ignoreUnknownKeys = true }

    fun readAsset(assetPath: String): String =
        assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }

    /**
     * Loads and validates a MapLibre style document. Throws [IllegalStateException] if the file
     * is not a style spec v8 object with sources and layers.
     */
    fun loadStyleJson(assetPath: String): String {
        val raw = readAsset(assetPath)
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: error("Style $assetPath is not a JSON object")

        val version = root["version"]?.jsonPrimitive?.intOrNull
        require(version == STYLE_SPEC_VERSION) {
            "Style $assetPath must declare version $STYLE_SPEC_VERSION (found $version)"
        }

        val sources = root["sources"] as? JsonObject
        require(!sources.isNullOrEmpty()) { "Style $assetPath has no sources" }

        val layers = root["layers"]?.jsonArray
        require(!layers.isNullOrEmpty()) { "Style $assetPath has no layers" }

        return raw
    }

    companion object {
        const val STYLE_SPEC_VERSION = 8
    }
}
