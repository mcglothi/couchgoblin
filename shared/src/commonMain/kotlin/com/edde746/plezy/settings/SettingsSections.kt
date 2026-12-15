package com.edde746.plezy.settings

import com.edde746.plezy.presentation.navigation.settingsSection
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.servers.LockGate

/** Fork: the settings-page ownership used by both the TV UI and remote-control lock gates. */
object SettingsSections {
    private val appearance = setOf(
        "tv_keyboard", "tv_keyboard_size", "theme_mode", "custom_theme_palette", "background_texture", "corner_glow", "base16_scheme", "base16_accent",
        "base16_installed", "visual_effects", "view_mode", "library_density", "grid_spacing", "automotive_ui_scale",
        "show_hero_section", "home_backdrop", "home_trailer_previews", "home_trailer_preview_sound", "home_preview_delay", "theme_music", "theme_music_volume", "home_focus_info",
        "home_focus_info_size", "home_focus_info_artwork", "home_focus_info_title_size", "home_shortcuts", "home_card_size",
        "full_screen_descriptions", "merge_duplicate_copies", "search_seerr", "seerr_requests", "home_ready_to_watch",
        "home_because_you_watched", "home_top_rated", "home_more_from_person", "home_finish_collection", "friends_activity",
        "show_original_titles", "library_quick_filters", "sidebar_libraries", "sidebar_library_pins", "streaming_services",
        "downloads_in_sidebar", "collections_own_section", "advanced_settings", "sidebar_position", "surface_card_sizes",
        "text_scale_titles", "text_scale_headers", "text_scale_metadata", "text_scale_settings", "text_scale_sidebar",
        "text_scale_descriptions", "text_scale_cards", "tv_full_card_layout", "focus_glow", "use_global_hubs",
        "show_server_name_on_hubs", "group_libraries_by_server", "show_explore_tab", "always_keep_sidebar_open",
        "show_unwatched_count", "show_watched_indicators", "show_episode_number_on_cards", "show_season_posters_on_tabs",
        "hide_spoilers", "show_nav_bar_labels", "live_tv_default_favorites", "episode_poster_mode",
        "continue_watching_action", "episode_action", "sidebar_shortcuts",
    )
    private val video = setOf(
        "enable_hardware_decoding", "enable_hdr", "hdr_tone_mapping", "seek_time_small", "seek_time_large", "rewind_on_resume",
        "sleep_timer_duration", "audio_sync_offset", "subtitle_sync_offset", "subtitle_search_language", "volume", "rotation_locked",
        "remember_track_selections", "follow_server_track_selections", "show_chapter_markers_on_timeline", "click_video_toggles_playback",
        "skip_intro_mode", "skip_credits_mode", "force_skip_marker_fallback", "auto_skip_delay", "intro_pattern", "credits_pattern",
        "show_performance_overlay", "auto_hide_performance_overlay", "video_player_navigation_enabled",
        "match_content_frame_rate", "match_content_resolution", "match_refresh_rate",
        "match_dynamic_range", "display_switch_delay", "dv_conversion_mode", "disable_dolby_vision", "hdr_sdr_conversion",
        "default_quality_preset", "cellular_quality_preset", "direct_play_covered_quality", "refused_video_codecs",
        "auto_play_next_episode", "still_watching_episodes", "accelerating_seek", "shuffle_starts_from_beginning", "play_next_countdown", "gesture_brightness_swipe",
        "gesture_volume_swipe", "gesture_pinch_to_zoom", "remember_brightness_level", "remembered_brightness_level",
        "deinterlace_mode", "player_always_on_top", "specials_ordering", "use_external_player", "selected_external_player",
        "custom_external_players", "auto_pip", "exit_fullscreen_on_player_close", "ambient_lighting", "mpv_config_text",
        "mpv_config_presets", "global_shader_preset", "custom_shader_presets", "duplicate_version_choices", "media_version_preferences",
        "default_playback_speed", "default_box_fit_mode", "default_video_zoom", "playback_speed_scope", "shader_preset_scope",
        "box_fit_scope", "video_zoom_scope", "sync_offset_scope", "scoped_player_pref_values", "audio_passthrough",
        "audio_normalization", "night_mode", "downmix_style", "ambient_screensaver_minutes", "audio_channel_limit",
        "audio_downmix_normalize", "audio_output_device", "max_volume", "downmix_center_boost", "music_quality_preset",
        "music_volume", "resume_music_on_launch",
    )
    private val subtitles = setOf(
        "subtitle_font_size", "subtitle_text_color", "subtitle_border_size", "subtitle_border_color", "subtitle_background_color",
        "subtitle_background_opacity", "sub_ass_override", "subtitle_render_resolution", "subtitle_bold", "subtitle_italic",
        "subtitle_use_margins", "subtitle_position", "subtitle_font",
    )

    /** A deliberate GENERAL fallback covers exportable rows that are presented on General or platform-specific pages. */
    fun page(key: String): SettingsPageId = when (key) {
        in appearance -> SettingsPageId.APPEARANCE
        in video -> SettingsPageId.VIDEO_PLAYBACK
        in subtitles -> SettingsPageId.SUBTITLE_STYLING
        else -> SettingsPageId.GENERAL
    }

    fun gate(key: String): LockGate? = settingsSection(page(key))
}
