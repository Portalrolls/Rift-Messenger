package app.rift.messenger.auth

import app.rift.messenger.R

import android.app.Activity
import android.content.Context
import com.microsoft.identity.client.AcquireTokenParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.IMultipleAccountPublicClientApplication
import com.microsoft.identity.client.IPublicClientApplication
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.exception.MsalException

class MicrosoftSignInManager(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var client: IMultipleAccountPublicClientApplication? = null

    fun signIn(activity: Activity, onResult: (Result<String>) -> Unit) {
        val readyClient = client
        if (readyClient != null) {
            requestToken(readyClient, activity, onResult)
            return
        }

        PublicClientApplication.createMultipleAccountPublicClientApplication(
            appContext,
            R.raw.msal_config,
            object : IPublicClientApplication.IMultipleAccountApplicationCreatedListener {
                override fun onCreated(application: IMultipleAccountPublicClientApplication) {
                    client = application
                    requestToken(application, activity, onResult)
                }

                override fun onError(exception: MsalException) {
                    onResult(Result.failure(exception))
                }
            }
        )
    }

    private fun requestToken(
        application: IMultipleAccountPublicClientApplication,
        activity: Activity,
        onResult: (Result<String>) -> Unit
    ) {
        val callback = object : AuthenticationCallback {
            override fun onSuccess(authenticationResult: IAuthenticationResult) {
                val token = authenticationResult.accessToken.orEmpty()
                if (token.isBlank()) {
                    onResult(Result.failure(IllegalStateException("Microsoft вернул пустой токен.")))
                } else {
                    onResult(Result.success(token))
                }
            }

            override fun onError(exception: MsalException) {
                onResult(Result.failure(exception))
            }

            override fun onCancel() {
                onResult(Result.failure(InterruptedException("Вход отменён.")))
            }
        }

        val parameters = AcquireTokenParameters.Builder()
            .startAuthorizationFromActivity(activity)
            .withScopes(arrayListOf("XboxLive.signin", "offline_access"))
            .withCallback(callback)
            .build()

        application.acquireToken(parameters)
    }
}
