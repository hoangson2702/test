package com.example.minimirror

import android.app.Application
import org.conscrypt.Conscrypt
import java.security.Security

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Conscrypt cung cấp TLS 1.3 + exportKeyingMaterial cần cho Wireless debugging
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
    }
}
