package com.tvremote.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.tvremote.app.Bg
import com.tvremote.app.Prefs
import com.tvremote.app.R
import com.tvremote.app.databinding.ActivityDeviceListBinding
import com.tvremote.app.discovery.TvDevice
import com.tvremote.app.discovery.TvDiscovery
import com.tvremote.app.net.CertManager
import com.tvremote.app.net.Tls
import com.tvremote.app.pairing.PairingClient

/** Finds TVs on the WiFi and pairs with one. Jumps straight to the remote if a TV is already paired. */
class DeviceListActivity : Activity() {

    private lateinit var b: ActivityDeviceListBinding
    private lateinit var prefs: Prefs
    private lateinit var adapter: ArrayAdapter<TvDevice>
    private val devices = ArrayList<TvDevice>()
    private var discovery: TvDiscovery? = null
    private var pairing: PairingClient? = null
    private val scanTimeout = Runnable { updateScanStatus(finished = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val pairHost = intent.getStringExtra(EXTRA_PAIR_HOST)
        if (savedInstanceState == null && pairHost == null && !intent.getBooleanExtra(EXTRA_NO_AUTO, false)) {
            val last = prefs.lastHost
            if (last != null && prefs.isPaired(last)) {
                openRemote()
                return
            }
        }

        b = ActivityDeviceListBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = object : ArrayAdapter<TvDevice>(this, R.layout.item_tv, R.id.name, devices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val d = devices[position]
                v.findViewById<TextView>(R.id.host).text =
                    if (prefs.isPaired(d.host)) "${d.host}  ·  paired" else d.host
                return v
            }
        }
        b.list.adapter = adapter
        b.list.setOnItemClickListener { _, _, pos, _ -> choose(devices[pos]) }
        b.btnRescan.setOnClickListener { rescan() }
        b.btnManual.setOnClickListener { askManualIp() }

        discovery = TvDiscovery(this) { addDevice(it) }

        // Create the phone's certificate early: RSA key generation is slow on old phones.
        val app = applicationContext
        Bg.io { runCatching { Tls.factory(app) } }

        if (pairHost != null) {
            startPairing(TvDevice(intent.getStringExtra(EXTRA_PAIR_NAME) ?: pairHost, pairHost))
        }
    }

    override fun onStart() {
        super.onStart()
        if (discovery != null) rescan()
    }

    override fun onStop() {
        super.onStop()
        discovery?.stop()
        Bg.main.removeCallbacks(scanTimeout)
    }

    override fun onDestroy() {
        super.onDestroy()
        pairing?.close()
        pairing = null
    }

    private fun rescan() {
        val d = discovery ?: return
        d.stop()
        devices.clear()
        adapter.notifyDataSetChanged()
        updateScanStatus(finished = false)
        d.start()
        Bg.main.removeCallbacks(scanTimeout)
        Bg.main.postDelayed(scanTimeout, 10000)
    }

    private fun updateScanStatus(finished: Boolean) {
        b.progress.visibility = if (finished) View.GONE else View.VISIBLE
        b.scanStatus.text = when {
            !finished -> "TV dhoondh rahe hain…"
            devices.isEmpty() -> "Koi TV nahi mila. TV on hai aur same WiFi par hai? Ya IP se jodein."
            else -> "TV chunein"
        }
    }

    private fun addDevice(d: TvDevice) {
        val i = devices.indexOfFirst { it.host == d.host || it.name == d.name }
        if (i >= 0) devices[i] = d else devices.add(d)
        // The TV got a new IP address: keep the pairing.
        val lastHost = prefs.lastHost
        if (d.name == prefs.lastName && lastHost != null && lastHost != d.host && prefs.isPaired(lastHost)) {
            prefs.setPaired(d.host, true)
        }
        adapter.notifyDataSetChanged()
        b.scanStatus.text = "TV chunein"
    }

    private fun choose(d: TvDevice) {
        if (prefs.isPaired(d.host)) {
            remember(d)
            openRemote()
        } else {
            startPairing(d)
        }
    }

    private fun remember(d: TvDevice) {
        prefs.lastHost = d.host
        prefs.lastName = d.name
    }

    private fun openRemote() {
        startActivity(Intent(this, RemoteActivity::class.java))
        finish()
    }

    private fun askManualIp() {
        val input = EditText(this).apply {
            hint = "Jaise 192.168.1.5"
            inputType = InputType.TYPE_CLASS_PHONE
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("TV ka IP address")
            .setMessage("TV par: Settings → Network & Internet → apna WiFi → IP address")
            .setView(padded(input))
            .setPositiveButton("Jodein") { _, _ ->
                val ip = input.text.toString().trim()
                if (ip.isNotEmpty()) choose(TvDevice(ip, ip))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startPairing(d: TvDevice) {
        pairing?.close()
        pairing = null
        val progress = AlertDialog.Builder(this)
            .setTitle(d.name)
            .setMessage("TV se jud rahe hain…\n(Pehli baar thoda samay lag sakta hai)")
            .setCancelable(false)
            .show()
        val app = applicationContext
        Bg.io {
            try {
                val factory = Tls.factory(app)
                val pc = PairingClient(d.host, factory, CertManager.get(app).publicKey)
                pc.start(Build.MODEL ?: "Phone")
                Bg.ui {
                    if (isFinishing) {
                        pc.close()
                    } else {
                        progress.dismiss()
                        pairing = pc
                        askCode(d, pc)
                    }
                }
            } catch (e: Exception) {
                Bg.ui {
                    if (!isFinishing) {
                        progress.dismiss()
                        showError(
                            "${d.name} se pairing shuru nahi hui.",
                            "Check karein: TV on hai, phone aur TV ek hi WiFi par hain.\n\n(${e.message})"
                        )
                    }
                }
            }
        }
    }

    private fun askCode(d: TvDevice, pc: PairingClient) {
        val input = EditText(this).apply {
            hint = "A1B2C3"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(6))
            textSize = 26f
            gravity = Gravity.CENTER
            letterSpacing = 0.3f
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("TV par dikh raha code daalein")
            .setView(padded(input))
            .setPositiveButton("Pair", null)
            .setNegativeButton("Cancel") { _, _ ->
                pc.close()
                pairing = null
            }
            .setCancelable(false)
            .create()
        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                val code = input.text.toString().trim()
                if (code.length != 6) {
                    input.error = "6 akshar ka code daalein"
                    return@setOnClickListener
                }
                button.isEnabled = false
                Bg.io {
                    val result = try {
                        pc.finish(code)
                    } catch (e: Exception) {
                        PairingClient.Result.FAILED
                    }
                    Bg.ui {
                        if (isFinishing) return@ui
                        when (result) {
                            PairingClient.Result.OK -> {
                                dialog.dismiss()
                                pc.close()
                                pairing = null
                                prefs.setPaired(d.host, true)
                                remember(d)
                                Toast.makeText(this, "Pair ho gaya!", Toast.LENGTH_SHORT).show()
                                openRemote()
                            }
                            PairingClient.Result.WRONG_CODE -> {
                                button.isEnabled = true
                                input.error = "Code galat hai, TV par dobara dekhein"
                            }
                            PairingClient.Result.FAILED -> {
                                dialog.dismiss()
                                pc.close()
                                pairing = null
                                showError("Pairing fail ho gayi.", "TV par code ki screen band ho gayi hogi. Dobara try karein.")
                            }
                        }
                    }
                }
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun showError(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun padded(view: View): View {
        val pad = (20 * resources.displayMetrics.density).toInt()
        return FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(view)
        }
    }

    companion object {
        const val EXTRA_NO_AUTO = "no_auto"
        const val EXTRA_PAIR_HOST = "pair_host"
        const val EXTRA_PAIR_NAME = "pair_name"
    }
}
