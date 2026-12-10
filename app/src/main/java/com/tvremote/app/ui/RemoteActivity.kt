package com.tvremote.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.tvremote.app.Bg
import com.tvremote.app.Prefs
import com.tvremote.app.R
import com.tvremote.app.databinding.ActivityRemoteBinding
import com.tvremote.app.net.Tls
import com.tvremote.app.remote.RemoteClient

class RemoteActivity : Activity(), RemoteClient.Listener {

    private lateinit var b: ActivityRemoteBinding
    private lateinit var prefs: Prefs
    private lateinit var host: String
    private var client: RemoteClient? = null
    private var started = false
    private var failures = 0
    private var pendingText: String? = null
    private var suppressWatcher = false
    private var pairDialog: AlertDialog? = null
    private val reconnect = Runnable { connect() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val last = prefs.lastHost
        if (last == null) {
            openDeviceList(null)
            return
        }
        host = last
        b = ActivityRemoteBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.tvName.text = prefs.lastName ?: host
        setupButtons()
    }

    override fun onStart() {
        super.onStart()
        if (!::b.isInitialized) return
        started = true
        failures = 0
        connect()
    }

    override fun onStop() {
        super.onStop()
        started = false
        Bg.main.removeCallbacks(reconnect)
        client?.close()
        client = null
    }

    // ---- Connection ----

    private fun connect() {
        Bg.main.removeCallbacks(reconnect)
        client?.close()
        client = null
        setStatus("Jud rahe hain…", R.color.muted)
        val app = applicationContext
        Bg.io {
            try {
                val factory = Tls.factory(app)
                Bg.ui {
                    if (started && !isFinishing) {
                        client = RemoteClient(host, factory, this).also { it.connect() }
                    }
                }
            } catch (e: Exception) {
                Bg.ui { if (started) onDisconnected(false, e.message) }
            }
        }
    }

    override fun onConnected() {
        failures = 0
        setStatus("Jud gaya", R.color.ok)
        pendingText?.let { text ->
            pendingText = null
            Bg.main.postDelayed({ client?.sendText(text) }, 400)
        }
    }

    override fun onDisconnected(needsPairing: Boolean, error: String?) {
        client = null
        if (!started) return
        failures++
        if (needsPairing && failures >= 2) {
            setStatus("Is phone ko TV ke saath pair karna hoga", R.color.error)
            askToPair()
            return
        }
        setStatus(
            if (failures > 3) "TV nahi mila. TV on hai? Same WiFi par hai?" else "Connection toota, dobara jud rahe hain…",
            R.color.error
        )
        Bg.main.postDelayed(reconnect, minOf(failures * 2000L, 10000L))
    }

    override fun onVolume(level: Int, max: Int, muted: Boolean) {
        if (max <= 0) return
        b.tvVolume.text = if (muted) "· Mute" else "· Vol $level"
    }

    private fun askToPair() {
        if (pairDialog?.isShowing == true) return
        pairDialog = AlertDialog.Builder(this)
            .setTitle("Pairing chahiye")
            .setMessage("TV is phone ko nahi pehchan raha. Dobara pair karein? TV par ek code aayega.")
            .setPositiveButton("Pair karein") { _, _ ->
                prefs.setPaired(host, false)
                openDeviceList(host)
            }
            .setNegativeButton("Dobara try") { _, _ ->
                failures = 0
                connect()
            }
            .show()
    }

    private fun openDeviceList(pairHost: String?) {
        val i = Intent(this, DeviceListActivity::class.java)
            .putExtra(DeviceListActivity.EXTRA_NO_AUTO, true)
        if (pairHost != null) {
            i.putExtra(DeviceListActivity.EXTRA_PAIR_HOST, pairHost)
            i.putExtra(DeviceListActivity.EXTRA_PAIR_NAME, prefs.lastName ?: pairHost)
        }
        startActivity(i)
        finish()
    }

    private fun setStatus(text: String, colorRes: Int) {
        b.tvStatus.text = text
        @Suppress("DEPRECATION")
        b.tvStatus.setTextColor(resources.getColor(colorRes))
    }

    // ---- Buttons ----

    private fun setupButtons() {
        repeatKey(b.btnUp, KeyEvent.KEYCODE_DPAD_UP)
        repeatKey(b.btnDown, KeyEvent.KEYCODE_DPAD_DOWN)
        repeatKey(b.btnLeft, KeyEvent.KEYCODE_DPAD_LEFT)
        repeatKey(b.btnRight, KeyEvent.KEYCODE_DPAD_RIGHT)
        tapKey(b.btnOk, KeyEvent.KEYCODE_DPAD_CENTER)

        tapKey(b.btnPower, KeyEvent.KEYCODE_POWER)
        tapKey(b.btnInput, KeyEvent.KEYCODE_TV_INPUT)
        tapKey(b.btnSettings, KeyEvent.KEYCODE_SETTINGS)
        tapKey(b.btnBack, KeyEvent.KEYCODE_BACK)
        tapKey(b.btnHome, KeyEvent.KEYCODE_HOME)
        tapKey(b.btnPlay, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        tapKey(b.btnMenu, KeyEvent.KEYCODE_MENU)
        tapKey(b.btnMute, KeyEvent.KEYCODE_VOLUME_MUTE)

        repeatKey(b.btnVolUp, KeyEvent.KEYCODE_VOLUME_UP)
        repeatKey(b.btnVolDown, KeyEvent.KEYCODE_VOLUME_DOWN)
        repeatKey(b.btnChUp, KeyEvent.KEYCODE_CHANNEL_UP)
        repeatKey(b.btnChDown, KeyEvent.KEYCODE_CHANNEL_DOWN)

        app(b.appYoutube, "https://www.youtube.com")
        app(b.appNetflix, "https://www.netflix.com/title")
        app(b.appPrime, "https://app.primevideo.com")
        app(b.appHotstar, "market://launch?id=in.startv.hotstartvonly")

        b.btnMic.setOnClickListener { haptic(it); startVoice() }
        b.btnMic.setOnLongClickListener {
            prefs.voiceLang = if (prefs.voiceLang == "hi-IN") "en-IN" else "hi-IN"
            toast(if (prefs.voiceLang == "hi-IN") "Voice: Hindi" else "Voice: English")
            true
        }
        b.btnKeyboard.setOnClickListener { haptic(it); showKeyboard(true) }
        b.btnCloseKb.setOnClickListener { showKeyboard(false) }
        b.btnChange.setOnClickListener { openDeviceList(null) }
        b.btnMore.setOnClickListener {
            haptic(it)
            val show = b.extraPanel.visibility != View.VISIBLE
            b.extraPanel.visibility = if (show) View.VISIBLE else View.GONE
            it.animate().rotation(if (show) 90f else 0f).setDuration(150)
            if (show) b.extraPanel.post { (b.extraPanel.parent.parent as? android.widget.ScrollView)?.smoothScrollTo(0, b.extraPanel.bottom) }
        }

        b.input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!suppressWatcher) client?.sendText(s?.toString() ?: "")
            }
        })
        b.input.setOnEditorActionListener { _, _, _ ->
            sendKey(KeyEvent.KEYCODE_ENTER)
            true
        }
    }

    private fun tapKey(v: View, keyCode: Int) {
        v.setOnClickListener {
            haptic(it)
            sendKey(keyCode)
        }
    }

    private fun repeatKey(v: View, keyCode: Int) {
        v.setOnTouchListener(RepeatTouchListener { sendKey(keyCode) })
    }

    private fun app(v: View, link: String) {
        v.setOnClickListener {
            haptic(it)
            val c = client
            if (c?.isReady == true) c.launchApp(link) else notConnected()
        }
    }

    private fun sendKey(keyCode: Int) {
        val c = client
        if (c?.isReady == true) c.sendKey(keyCode) else notConnected()
    }

    private fun notConnected() {
        b.tvStatus.animate().alpha(0.2f).setDuration(80).withEndAction {
            b.tvStatus.animate().alpha(1f).setDuration(120)
        }
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    // Phone volume buttons control the TV volume.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (::b.isInitialized) sendKey(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
        return super.onKeyUp(keyCode, event)
    }

    // ---- Keyboard ----

    private fun showKeyboard(show: Boolean) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (show) {
            b.keyboardPanel.visibility = View.VISIBLE
            b.input.requestFocus()
            b.input.post { imm.showSoftInput(b.input, InputMethodManager.SHOW_IMPLICIT) }
            if (client?.textFieldSeen != true) toast("TV par pehle search box kholein, phir type karein")
        } else {
            imm.hideSoftInputFromWindow(b.input.windowToken, 0)
            setInputSilently("")
            b.keyboardPanel.visibility = View.GONE
        }
    }

    private fun setInputSilently(text: String) {
        suppressWatcher = true
        b.input.setText(text)
        b.input.setSelection(text.length)
        suppressWatcher = false
    }

    // ---- Voice ----

    private fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.voiceLang)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Boliye… (TV par search box khula ho)")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_VOICE)
        } catch (e: ActivityNotFoundException) {
            toast("Is phone mein voice typing nahi hai. Google app install/update karein.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        b.keyboardPanel.visibility = View.VISIBLE
        setInputSilently(text)
        val c = client
        if (c?.isReady == true) c.sendText(text) else pendingText = text
        toast("TV par bheja: $text")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_VOICE = 1
    }
}
