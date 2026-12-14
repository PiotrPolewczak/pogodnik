package pl.pogodnik.domain.notify

enum class NotificationChannelId(val rawId: String) {
    /** Spike 1.3: na One UI 9 widoczne na blokadzie; ostatecznie IMPORTANCE_DEFAULT bez dźwięku/wibracji. */
    LOCK_SCREEN_CARD("lock_screen_card"),
    MORNING_BRIEF("morning_brief"),
    RAIN_ALERT("rain_alert"),
    STORM_ALERT("storm_alert"),
    ICE_ALERT("ice_alert"),
    IMGW_WARNING("imgw_warning"),
    /** Postęp generowania teł miast (cichy, prywatny na blokadzie — nie miesza się z kartą pogody). */
    CITY_BACKGROUNDS("city_backgrounds"),
    ;

    companion object {
        /** Kanały testowe ze Spike'a 1.3, usuwane przy starcie, aby nie zostały w ustawieniach systemu. */
        val LEGACY_RAW_IDS: List<String> = listOf(
            "lock_screen_weather_card",
            "lock_screen_weather_card_default",
        )
    }
}

data class WeatherNotification(
    val id: Int,
    val channel: NotificationChannelId,
    val title: String,
    val body: String,
    val expandedBody: String? = null,
    val publicVisibility: Boolean = false,
    val silent: Boolean = false,
    val onlyAlertOnce: Boolean = false,
    val ongoing: Boolean = false,
    /** Duża ikona pogody (renderowana przez publikującego); `null` = bez ikony. */
    val iconCategory: pl.pogodnik.domain.model.WeatherIconCategory? = null,
    val iconIsDay: Boolean = true,
    /** Czas danych pokazywany w nagłówku powiadomienia (np. pobrania prognozy). */
    val whenEpochMillis: Long? = null,
)

interface NotificationChannels {
    fun ensureChannelsCreated()
}

interface NotificationPublisher {
    fun hasNotificationPermission(): Boolean
    fun publish(notification: WeatherNotification): Boolean
    fun cancel(notificationId: Int)
}
