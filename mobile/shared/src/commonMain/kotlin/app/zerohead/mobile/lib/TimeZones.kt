package app.zerohead.mobile.lib

import kotlinx.datetime.TimeZoneContext
import kotlin.math.abs
import kotlin.time.Instant

/** Keep the cities of IANA's zone.tab, even where two countries now share a clock. The
 * platform lists also include old spellings and links from tzdb's backward file. */
private val areas = setOf("Africa", "America", "Antarctica", "Arctic", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")
private val oldNames = setOf(
    "Africa/Asmera", "Africa/Timbuktu", "America/Argentina/ComodRivadavia", "America/Atka", "America/Buenos_Aires",
    "America/Catamarca", "America/Coral_Harbour", "America/Cordoba", "America/Ensenada", "America/Fort_Wayne",
    "America/Godthab", "America/Indianapolis", "America/Jujuy", "America/Knox_IN", "America/Louisville", "America/Mendoza",
    "America/Montreal", "America/Nipigon", "America/Pangnirtung", "America/Porto_Acre", "America/Rainy_River", "America/Rosario",
    "America/Santa_Isabel", "America/Shiprock", "America/Thunder_Bay", "America/Virgin", "America/Yellowknife", "Antarctica/South_Pole",
    "Asia/Ashkhabad", "Asia/Calcutta", "Asia/Choibalsan", "Asia/Chongqing", "Asia/Chungking", "Asia/Dacca", "Asia/Harbin",
    "Asia/Istanbul", "Asia/Kashgar", "Asia/Katmandu", "Asia/Macao", "Asia/Rangoon", "Asia/Saigon", "Asia/Tel_Aviv",
    "Asia/Thimbu", "Asia/Ujung_Pandang", "Asia/Ulan_Bator", "Atlantic/Faeroe", "Atlantic/Jan_Mayen",
    "Australia/ACT", "Australia/Canberra", "Australia/Currie", "Australia/LHI", "Australia/NSW", "Australia/North",
    "Australia/Queensland", "Australia/South", "Australia/Tasmania", "Australia/Victoria", "Australia/West", "Australia/Yancowinna",
    "Europe/Belfast", "Europe/Kiev", "Europe/Nicosia", "Europe/Tiraspol", "Europe/Uzhgorod", "Europe/Zaporozhye",
    "Pacific/Enderbury", "Pacific/Johnston", "Pacific/Ponape", "Pacific/Samoa", "Pacific/Truk", "Pacific/Yap",
)

internal val zoneNames by lazy {
    listOf("UTC") + TimeZoneContext.System.availableZoneIds()
        .filter { it.substringBefore('/') in areas && it !in oldNames }
        .sortedBy { it.substringAfterLast('/') }
}

internal fun matchingZones(search: String): List<String> {
    val text = search.trim().replace(' ', '_')
    return zoneNames.filter { it.contains(text, ignoreCase = true) }
}

internal fun zoneWords(name: String, now: Long): String {
    if (name in setOf("UTC", "Etc/UTC", "GMT", "Etc/GMT")) return "UTC"
    val zone = TimeZoneContext.System.getOrNull(name) ?: return name
    val seconds = zone.offsetAt(Instant.fromEpochMilliseconds(now)).totalSeconds
    val minutes = abs(seconds) / 60
    val offset = if (seconds == 0) "" else buildString {
        append(if (seconds < 0) '-' else '+')
        append(minutes / 60)
        if (minutes % 60 != 0) append(":" + (minutes % 60).toString().padStart(2, '0'))
    }
    return name.substringAfterLast('/').replace('_', ' ') + " (UTC$offset)"
}
