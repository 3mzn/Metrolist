package com.metrolist.innertube.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

enum class MusicMembership { UNKNOWN, FREE, PREMIUM }

/**
 * Reads the membership from the entries of YouTube Music's account menu, by page and icon because
 * titles are translated. "Get Music Premium" proves a free account. "Paid memberships" without
 * that offer means Music Premium. With neither, as in countries without Music Premium, the menu
 * does not say. Ported from upstream cb7bfa91b (#6790).
 */
fun parseMusicMembership(rawBody: String): MusicMembership {
    val menu = Json.parseToJsonElement(rawBody).jsonObject
    // Signed-out menus have no header and offer Music Premium too.
    if (menu.findObject("activeAccountHeaderRenderer") == null) return MusicMembership.UNKNOWN
    val entries = buildList { menu.collectObjects("compactLinkRenderer", this) }

    val targets = buildList { entries.forEach { it.collectTargets(this) } }

    fun opensPath(path: String) = targets.any { it.substringBefore('?').endsWith(path) }

    fun hasIcon(type: String) = entries.any { ((it["icon"] as? JsonObject)?.get("iconType") as? JsonPrimitive)?.contentOrNull == type }

    return when {
        opensPath("/music_premium") -> MusicMembership.FREE

        // A Music Premium member might be offered an upgrade to YouTube Premium. Calling them free would lower their bitrate.
        "SPunlimited" in targets || hasIcon("UNLIMITED") -> MusicMembership.UNKNOWN

        "SPmemberships" in targets || opensPath("/paid_memberships") || hasIcon("MONETIZATION_ON") -> MusicMembership.PREMIUM

        else -> MusicMembership.UNKNOWN
    }
}

private fun JsonElement.collectObjects(
    key: String,
    into: MutableList<JsonObject>,
) {
    when (this) {
        is JsonObject -> {
            (this[key] as? JsonObject)?.let(into::add)
            values.forEach { it.collectObjects(key, into) }
        }

        is JsonArray -> {
            forEach { it.collectObjects(key, into) }
        }

        else -> {}
    }
}

/** The pages an entry opens: browse IDs and URLs. */
private fun JsonElement.collectTargets(into: MutableList<String>) {
    when (this) {
        is JsonObject -> {
            forEach { (key, value) ->
                if (key == "browseId" || key == "canonicalBaseUrl" || key == "url") {
                    (value as? JsonPrimitive)?.contentOrNull?.let(into::add)
                } else {
                    value.collectTargets(into)
                }
            }
        }

        is JsonArray -> {
            forEach { it.collectTargets(into) }
        }

        else -> {}
    }
}

private fun JsonElement.findObject(key: String): JsonObject? =
    when (this) {
        is JsonObject -> (this[key] as? JsonObject) ?: values.firstNotNullOfOrNull { it.findObject(key) }
        is JsonArray -> firstNotNullOfOrNull { it.findObject(key) }
        else -> null
    }
