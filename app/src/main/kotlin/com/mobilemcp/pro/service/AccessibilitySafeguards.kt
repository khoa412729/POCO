package com.mobilemcp.pro.service

/**
 * Global navigation actions. POCO adds no authorization, platform-surface, sensitive-window,
 * effect-label or coordinate-intent policy here: Android alone decides what an
 * accessibility service may touch, and it refuses the rest by itself.
 */
internal fun isNavigationAction(action:String)=action in setOf("back","home","recents","notifications","quick_settings")
