package com.kododake.aabrowser

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Entry point for Android Auto (phone-connected) and AAOS Car App Library.
 * Without this service, Android Auto will never show the app in the launcher.
 */
class AABrowserCarService : CarAppService() {

    // Allow all hosts: this app is sideloaded and not distributed via Play Store.
    override fun createHostValidator(): HostValidator =
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = AABrowserCarSession()
}
