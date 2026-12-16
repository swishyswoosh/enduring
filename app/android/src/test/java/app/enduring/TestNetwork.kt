package app.enduring

import android.content.Context
import android.net.ConnectivityManager
import org.junit.Assert.assertNotNull
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkInfo

@Suppress("DEPRECATION")
internal fun connectTestWifi(context: Context) {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val wifi = ShadowNetworkInfo.newInstance(
        android.net.NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true,
        android.net.NetworkInfo.State.CONNECTED,
    )
    shadowOf(manager).setActiveNetworkInfo(wifi)
    assertNotNull(manager.activeNetwork)
}
