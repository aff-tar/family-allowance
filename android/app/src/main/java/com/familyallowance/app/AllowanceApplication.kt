package com.familyallowance.app

import android.app.Application
import com.familyallowance.app.data.auth.GoogleAuthManager
import com.familyallowance.app.data.local.SessionStore
import com.familyallowance.app.data.remote.SheetsApi
import com.familyallowance.app.data.remote.SheetsHttpClientFactory
import com.familyallowance.app.data.repository.FamilyRepository

class AppContainer(application: Application) {
    val sessionStore = SessionStore(application)
    val authManager = GoogleAuthManager(application)
    val sheetsApi: SheetsApi = SheetsHttpClientFactory.createSheetsApi(
        okHttpClient = SheetsHttpClientFactory.createOkHttpClient(enableLogging = BuildConfig.DEBUG),
        tokenProvider = authManager,
        accountEmailProvider = { sessionStore.getSession().email },
    )
    val repository = FamilyRepository(sheetsApi)
}

class AllowanceApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
