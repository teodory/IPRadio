package com.example.ipradio

import android.content.Context
import android.content.SharedPreferences

internal const val MUSICBRAINZ_ARTWORK_ENABLED = "musicbrainz_artwork_enabled"
internal const val BIG_PLAYER_ENABLED = "big_player_enabled"
internal const val DARK_MODE_ENABLED = "dark_mode_enabled"
internal const val STATION_LOGO_ON_ARTWORK_ENABLED = "station_logo_on_artwork_enabled"

internal val Context.radioPreferences: SharedPreferences
    get() = getSharedPreferences("radio_preferences", Context.MODE_PRIVATE)
