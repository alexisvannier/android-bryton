package fr.brytonfit

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var button: Button
    private lateinit var check: Button
    private lateinit var counter: TextView
    private lateinit var bar: ProgressBar
    private lateinit var journal: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        button = Button(this).apply { setOnClickListener { toggle() } }
        check = Button(this).apply {
            text = "Vérifier maintenant"
            setOnClickListener { startForegroundService(Intent(context, SyncService::class.java)) }
        }
        val quit = Button(this).apply {
            text = "Quitter"
            setOnClickListener {
                stopService(Intent(context, SyncService::class.java))
                finishAndRemoveTask()
            }
        }
        counter = TextView(this).apply { textSize = 20f }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        journal = TextView(this).apply { setTextIsSelectable(true) }
        val pad = (16 * resources.displayMetrics.density).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(pad, pad, pad, pad)
            addView(button)
            addView(check)
            addView(quit)
            addView(counter)
            addView(bar)
            addView(ScrollView(context).apply { addView(journal) })
        })
    }

    override fun onStart() {
        super.onStart()
        Journal.onChange = ::refresh
        refresh()
    }

    override fun onStop() {
        Journal.onChange = null
        super.onStop()
    }

    private fun toggle() {
        val service = Intent(this, SyncService::class.java)
        when {
            SyncService.running -> stopService(service)
            checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ->
                requestPermissions(arrayOf(BLUETOOTH_CONNECT, POST_NOTIFICATIONS), 1)
            else -> startForegroundService(service)
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (checkSelfPermission(BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            startForegroundService(Intent(this, SyncService::class.java))
        } else {
            Journal.add("Autorisation « Appareils à proximité » refusée")
        }
    }

    private fun refresh() {
        button.text = if (SyncService.running) "Arrêter" else "Démarrer"
        check.isEnabled = SyncService.running
        val progress = SyncService.progress
        val visibility = if (progress == null) View.GONE else View.VISIBLE
        counter.visibility = visibility
        bar.visibility = visibility
        if (progress != null) {
            counter.text = progress.text
            bar.max = progress.total
            bar.progress = progress.current
        }
        journal.text = Journal.text()
    }
}
