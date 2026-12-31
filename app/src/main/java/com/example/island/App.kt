package com.example.island

import android.app.Application
import android.content.Context

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            getSharedPreferences("crash", Context.MODE_PRIVATE)
                .edit().putString("log", error.stackTraceToString()).commit()
            old?.uncaughtException(thread, error)
        }
    }
}
