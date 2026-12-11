package app.multica.shell

import android.app.Application
import android.os.Build
import android.webkit.WebView

class ShellApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 28) {
            getSharedPreferences("shell", MODE_PRIVATE).getString("profile_suffix", null)
                ?.let(WebView::setDataDirectorySuffix)
        }
    }
}
