package com.decisionmaker.app

import android.app.Application

/** Holds the one [SessionController] for the app process. */
class DecisionMakerApp : Application() {

    val controller by lazy { SessionController(this) }
}
