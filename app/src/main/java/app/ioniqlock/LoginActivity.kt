package app.ioniqlock

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Shows Hyundai's own EU login page (so captcha / 2FA work), then catches the redirect that
 * carries the one-time authorization code and exchanges it for a refresh token.
 * Your password is typed into Hyundai's page only; this app never sees or stores it.
 */
class LoginActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var handled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Sign in to Bluelink"

        status = TextView(this).apply {
            text = "Sign in with your Hyundai account. If you end up on a page that doesn't close " +
                "automatically, press Continue."
            setPadding(24, 16, 24, 8)
        }
        val cont = Button(this).apply {
            text = "Continue"
            setOnClickListener { web.loadUrl(Bluelink.AUTHORIZE_URL) }
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    intercept(request.url)

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (intercept(Uri.parse(url))) view.stopLoading()
                }
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(cont, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        web.loadUrl(Bluelink.AUTHORIZE_URL)
    }

    /** Returns true if this URL is the redirect carrying the auth code (navigation is blocked). */
    private fun intercept(uri: Uri): Boolean {
        if (!uri.toString().startsWith(Bluelink.REDIRECT_URI)) return false
        val code = uri.getQueryParameter("code") ?: return false
        if (handled) return true
        handled = true
        status.text = "Signed in – fetching token…"
        val prefs = Prefs(this)
        Thread {
            val result = runCatching { BluelinkClient(prefs).exchangeAuthCode(code) }
            runOnUiThread {
                result.onSuccess {
                    prefs.log("Signed in to Bluelink")
                    Toast.makeText(this, "Signed in", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                }.onFailure {
                    handled = false
                    prefs.log("Sign-in failed: ${it.message}")
                    status.text = "Sign-in failed: ${it.message}"
                }
            }
        }.start()
        return true
    }
}
