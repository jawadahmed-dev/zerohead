package app.zerohead.mobile.character

import app.zerohead.mobile.model.BotLook

/* A port of `web/src/components/character`, file by file: look, moods, props and draw. */

/** Every body a bot can have, in the order the choice shows them. [id] is the computer's name for it. */
enum class Shape(val label: String, internal val eyes: Float, internal val hatY: Float, internal vararg val paths: String) {
    PUFF("Puff", 52f, 20f, round(50f, 54f, 38f)),
    BEAR("Bear", 57f, 28f, round(50f, 59f, 37f, 34f), round(21f, 25f, 11.5f), round(79f, 25f, 11.5f)),
    CAT("Cat", 56f, 26f, round(50f, 57f, 38f, 34f), "M15 48L13 9Q14 3 19 6L46 27Z", "M85 48L87 9Q86 3 81 6L54 27Z"),
    BUNNY("Bunny", 60f, 33f, round(50f, 62f, 34f, 31f), round(35f, 20f, 8.5f, 24f), round(65f, 20f, 8.5f, 24f)),
    CLOUD("Cloud", 56f, 17f, round(27f, 64f, 23f), round(50f, 46f, 29f), round(75f, 63f, 22f), round(50f, 68f, 30f, 23f)),
    GHOST("Ghost", 44f, 17f, "M50 12C74 12 87 30 87 52V86Q86 94 78 89L69 83 59 91Q50 97 41 91L31 83 22 89Q14 94 13 86V52C13 30 26 12 50 12Z"),
    LOAF("Loaf", 50f, 20f, "M30 18H70Q88 18 88 38V72Q88 92 68 92H32Q12 92 12 72V38Q12 18 30 18Z"),
    DROP("Drop", 58f, 26f, "M53 5C52 20 88 36 88 62C88 81 71 93 50 93S12 81 12 62C12 40 40 28 53 5Z"),
    ;

    val id: String get() = name.lowercase()
}

/** Hue, saturation and lightness of the fur, in degrees and percent. These belong to the characters and are no state. */
enum class Fur(val label: String, internal val hue: Float, internal val saturation: Float, internal val light: Float) {
    CORAL("Coral", 8f, 82f, 63f),
    TANGERINE("Tangerine", 27f, 90f, 58f),
    HONEY("Honey", 43f, 88f, 60f),
    MOSS("Moss", 140f, 38f, 52f),
    LAGOON("Lagoon", 178f, 52f, 46f),
    SKY("Sky", 212f, 85f, 62f),
    VIOLET("Violet", 260f, 72f, 68f),
    PINK("Pink", 334f, 78f, 69f),
    CREAM("Cream", 36f, 45f, 88f),
    ASH("Ash", 225f, 9f, 48f),
    ;

    val id: String get() = name.lowercase()
}

data class CharacterLook(val shape: Shape, val fur: Fur) {
    companion object {
        /** What the computer says, or the look of [agent]'s ID when it says none or one this app does not know. */
        fun of(look: BotLook?, agent: String): CharacterLook {
            val shape = Shape.entries.firstOrNull { it.id == look?.shape }
            val fur = Fur.entries.firstOrNull { it.id == look?.color }
            return if (shape != null && fur != null) CharacterLook(shape, fur) else lookOf(agent)
        }
    }
}

/** For an agent whose computer says no look: always the same one for the same ID, and the web's. */
fun lookOf(id: String): CharacterLook {
    var hash = 2166136261.toInt()
    for (char in id) hash = (hash xor char.code) * 16777619
    val mixed = ((hash xor (hash ushr 15)) * 2246822507L.toInt()).toUInt()
    return CharacterLook(
        Shape.entries[(mixed % Shape.entries.size.toUInt()).toInt()],
        Fur.entries[(mixed / Shape.entries.size.toUInt() % Fur.entries.size.toUInt()).toInt()],
    )
}

internal fun round(x: Float, y: Float, rx: Float, ry: Float = rx) = "M${x - rx} ${y}a$rx $ry 0 1 1 ${2 * rx} 0a$rx $ry 0 1 1 ${-2 * rx} 0Z"
