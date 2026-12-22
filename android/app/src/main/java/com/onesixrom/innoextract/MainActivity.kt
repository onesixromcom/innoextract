package com.onesixrom.innoextract

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Html
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var installerPath: EditText
    private lateinit var outputPath: EditText
    private lateinit var language: EditText
    private lateinit var password: EditText
    private lateinit var lowercase: CheckBox
    private lateinit var gog: CheckBox
    private lateinit var actionButtons: List<Button>
    private lateinit var browseButtons: List<Button>
    private lateinit var cancelButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var permissionWarning: TextView

    private val mainHandler = Handler(Looper.getMainLooper())

    // Output is collected on the worker thread and flushed to the UI periodically,
    // so that listing thousands of files doesn't flood the main thread.
    private val logLock = Any()
    private val pendingLog = StringBuilder()
    private val fullLog = StringBuilder()
    @Volatile private var pendingProgress: Float? = null
    @Volatile private var pendingProgressLabel = ""
    @Volatile private var running = false

    private val flushRunnable = object : Runnable {
        override fun run() {
            flushToUi()
            if (running) mainHandler.postDelayed(this, UI_FLUSH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        installerPath = findViewById(R.id.installerPath)
        outputPath = findViewById(R.id.outputPath)
        language = findViewById(R.id.language)
        password = findViewById(R.id.password)
        lowercase = findViewById(R.id.lowercase)
        gog = findViewById(R.id.gog)
        cancelButton = findViewById(R.id.cancel)
        progressBar = findViewById(R.id.progress)
        progressText = findViewById(R.id.progressText)
        logView = findViewById(R.id.log)
        logScroll = findViewById(R.id.logScroll)
        permissionWarning = findViewById(R.id.permissionWarning)

        val prefs = getPreferences(MODE_PRIVATE)
        installerPath.setText(prefs.getString(PREF_INSTALLER, ""))
        outputPath.setText(prefs.getString(PREF_OUTPUT, ""))

        browseButtons = listOf(findViewById(R.id.browseInstaller), findViewById(R.id.browseOutput))
        browseButtons[0].setOnClickListener {
            FileBrowser(this, FileBrowser.Kind.INSTALLER, startDirFor(installerPath.text.toString())) { file ->
                installerPath.setText(file.absolutePath)
                outputPath.setText(defaultOutputFor(file).absolutePath)
            }.show()
        }
        browseButtons[1].setOnClickListener {
            val current = outputPath.text.toString().ifBlank { installerPath.text.toString() }
            FileBrowser(this, FileBrowser.Kind.FOLDER, startDirFor(current)) { dir ->
                outputPath.setText(dir.absolutePath)
            }.show()
        }

        actionButtons = listOf(
            findViewById<Button>(R.id.actionInfo).also { b -> b.setOnClickListener { start(NativeLib.Mode.INFO) } },
            findViewById<Button>(R.id.actionList).also { b -> b.setOnClickListener { start(NativeLib.Mode.LIST) } },
            findViewById<Button>(R.id.actionTest).also { b -> b.setOnClickListener { start(NativeLib.Mode.TEST) } },
            findViewById<Button>(R.id.actionExtract).also { b -> b.setOnClickListener { start(NativeLib.Mode.EXTRACT) } },
        )
        cancelButton.setOnClickListener {
            NativeLib.cancel()
            cancelButton.isEnabled = false
        }
        permissionWarning.setOnClickListener { requestStoragePermission() }

        // App version comes from versionName (+ "-dev" for debug) in app/build.gradle.kts,
        // the innoextract version from the VERSION file (compiled into the native library).
        val appVersion = packageManager.getPackageInfo(packageName, 0).versionName
        appendLog("${getString(R.string.app_name)} $appVersion\n${NativeLib.version()}\n\n")
        flushToUi()
    }

    override fun onResume() {
        super.onResume()
        permissionWarning.visibility = if (hasStoragePermission()) View.GONE else View.VISIBLE
    }

    override fun onPause() {
        super.onPause()
        getPreferences(MODE_PRIVATE).edit()
            .putString(PREF_INSTALLER, installerPath.text.toString())
            .putString(PREF_OUTPUT, outputPath.text.toString())
            .apply()
    }

    // ------------------------------------------------------------------ about

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.about) {
            showAbout()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showAbout() {
        val info = NativeLib.releaseInfo()
        val appVersion = packageManager.getPackageInfo(packageName, 0).versionName
        fun esc(text: String) = TextUtils.htmlEncode(text)
        fun link(url: String) = "<a href=\"$url\">${esc(url)}</a>"

        val html = """
            <b>${esc(getString(R.string.app_name))}</b> $appVersion<br>
            Android app for extracting Inno Setup installers.<br>
            Source: ${link(APP_SOURCE_URL)}
            <br><br>
            <b>Powered by ${esc(info.name)}</b> ${esc(info.version)}<br>
            ${esc(info.innoSetupVersions)}<br><br>
            Original author: <b>Daniel Scharrer</b><br>
            Website: ${link("https://constexpr.org/innoextract/")}<br>
            Source: ${link("https://github.com/dscharrer/innoextract")}<br>
            Bug tracker: ${link(info.bugTracker)}<br><br>
            This app uses a modified version of innoextract: Android integration
            (progress reporting) and support for Inno Setup formats through 7.1.0
            by mplabsorg (${link("https://github.com/dscharrer/innoextract/pull/219")}).
            Please report problems with this app here, not to the original author.
            <br><br>
            <b>License</b><br>
            ${esc(info.copyright)}<br><br>
            <small>${esc(info.license.trim()).replace("\n", "<br>")}</small>
            <br><br>
            <b>Third-party libraries</b><br>
            Boost &#8212; Boost Software License 1.0<br>
            bzip2 &#8212; &#169; Julian Seward, BSD-style license<br>
            XZ Utils (liblzma) &#8212; BSD Zero Clause License<br>
            zlib &#8212; zlib license (Android system library)
        """.trimIndent()

        val padding = (20 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            this.text = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY)
            movementMethod = LinkMovementMethod.getInstance()
            setTextIsSelectable(false)
            setPadding(padding, padding / 2, padding, padding / 2)
            textSize = 14f
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.about)
            .setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ------------------------------------------------------------------ running innoextract

    private fun start(mode: NativeLib.Mode) {
        if (running) return
        if (!hasStoragePermission()) {
            requestStoragePermission()
            return
        }

        val installer = File(installerPath.text.toString().trim())
        if (!installer.isFile) {
            toast("Installer not found: ${installer.path}")
            return
        }
        if (outputPath.text.isBlank()) {
            outputPath.setText(defaultOutputFor(installer).absolutePath)
        }
        val output = File(outputPath.text.toString().trim())
        if (mode == NativeLib.Mode.EXTRACT && !output.isDirectory && !output.mkdirs()) {
            toast("Cannot create output folder: ${output.path}")
            return
        }

        synchronized(logLock) {
            pendingLog.setLength(0)
            fullLog.setLength(0)
        }
        logView.text = ""
        progressBar.isIndeterminate = false
        progressBar.progress = 0
        progressText.text = ""
        setRunning(true)

        val lang = language.text.toString().trim().ifEmpty { null }
        val pass = password.text.toString().ifEmpty { null }
        val lower = lowercase.isChecked
        val withGog = gog.isChecked

        appendLog("${mode.name.lowercase().replaceFirstChar { it.uppercase() }}: ${installer.path}\n")
        if (mode == NativeLib.Mode.EXTRACT) appendLog("Output: ${output.path}\n")
        appendLog("\n")

        Thread({
            val startTime = System.currentTimeMillis()
            val result = try {
                NativeLib.run(
                    installer.absolutePath, output.absolutePath, mode.id,
                    lower, lang, pass, withGog,
                    object : NativeLib.Callback {
                        override fun onLine(line: String, isError: Boolean) {
                            appendLog(if (isError) "! $line\n" else "$line\n")
                        }

                        override fun onProgress(value: Float, label: String) {
                            pendingProgressLabel = label
                            pendingProgress = value
                        }
                    },
                )
            } catch (t: Throwable) {
                appendLog("! ${t}\n")
                NativeLib.EXIT_USER_ERROR
            }
            val seconds = (System.currentTimeMillis() - startTime) / 1000.0
            mainHandler.post { onFinished(mode, result, seconds) }
        }, "innoextract").start()
    }

    private fun onFinished(mode: NativeLib.Mode, result: Int, seconds: Double) {
        setRunning(false)
        flushToUi()
        val status = when (result) {
            NativeLib.EXIT_SUCCESS -> "OK"
            NativeLib.EXIT_CANCELLED -> "cancelled"
            else -> "failed (code $result)"
        }
        if (result == NativeLib.EXIT_SUCCESS && (mode == NativeLib.Mode.EXTRACT || mode == NativeLib.Mode.TEST)) {
            progressBar.isIndeterminate = false
            progressBar.progress = progressBar.max
        }
        progressText.text = String.format("%s, %.1fs", status, seconds)
        appendLog(String.format("\n[%s in %.1f s]\n", status, seconds))
        flushToUi()
    }

    private fun setRunning(value: Boolean) {
        running = value
        actionButtons.forEach { it.isEnabled = !value }
        browseButtons.forEach { it.isEnabled = !value }
        cancelButton.isEnabled = value
        if (value) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            mainHandler.post(flushRunnable)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            mainHandler.removeCallbacks(flushRunnable)
        }
    }

    private fun appendLog(text: String) {
        synchronized(logLock) { pendingLog.append(text) }
    }

    private fun flushToUi() {
        val chunk: String
        synchronized(logLock) {
            if (pendingLog.isEmpty()) {
                chunk = ""
            } else {
                chunk = pendingLog.toString()
                pendingLog.setLength(0)
                fullLog.append(chunk)
            }
        }
        if (chunk.isNotEmpty()) {
            if (fullLog.length > MAX_LOG_CHARS) {
                // Keep the UI responsive on huge listings: only show the tail.
                fullLog.delete(0, fullLog.length - MAX_LOG_CHARS / 2)
                logView.text = fullLog
            } else {
                logView.append(chunk)
            }
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }

        val progress = pendingProgress
        if (progress != null) {
            pendingProgress = null
            if (progress < 0f) {
                progressBar.isIndeterminate = true
                progressText.text = pendingProgressLabel.trim()
            } else {
                progressBar.isIndeterminate = false
                progressBar.progress = (progress * progressBar.max).toInt()
                progressText.text = String.format("%5.1f%% %s", progress * 100f, pendingProgressLabel.trim())
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun defaultOutputFor(installer: File): File {
        val parent = installer.absoluteFile.parentFile ?: Environment.getExternalStorageDirectory()
        return File(parent, installer.nameWithoutExtension)
    }

    private fun startDirFor(path: String): File {
        var f: File? = if (path.isBlank()) null else File(path)
        while (f != null && !f.isDirectory) f = f.parentFile
        return f ?: Environment.getExternalStorageDirectory()
    }

    private fun hasStoragePermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE,
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onResume()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    /** Simple dialog-based file/folder chooser working on plain paths (needs all-files access). */
    private class FileBrowser(
        private val activity: Activity,
        private val kind: Kind,
        startDir: File,
        private val onSelected: (File) -> Unit,
    ) {
        enum class Kind { INSTALLER, FOLDER }

        private var dir: File = startDir
        private var dialog: AlertDialog? = null

        fun show() {
            dialog?.dismiss()

            val entries = mutableListOf<Pair<String, File?>>() // label -> target (null = roots)
            val parent = dir.parentFile
            if (parent != null && parent.canRead()) {
                entries += "⬆  .." to parent
            } else {
                entries += "⬆  Storage volumes" to null
            }
            val children = dir.listFiles()?.toList().orEmpty()
                .filter { !it.isHidden }
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            for (child in children) {
                if (child.isDirectory) {
                    entries += "📁  ${child.name}" to child
                } else if (kind == Kind.INSTALLER && child.name.endsWith(".exe", ignoreCase = true)) {
                    entries += "📦  ${child.name}  (${formatSize(child.length())})" to child
                }
            }

            val builder = AlertDialog.Builder(activity)
                .setTitle(dir.absolutePath)
                .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                    val target = entries[which].second
                    when {
                        target == null -> showRoots()
                        target.isDirectory -> { dir = target; show() }
                        else -> onSelected(target)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
            if (kind == Kind.FOLDER) {
                builder.setPositiveButton(R.string.select_folder) { _, _ -> onSelected(dir) }
                builder.setNeutralButton(R.string.new_folder) { _, _ -> askNewFolder() }
            }
            dialog = builder.show()
        }

        private fun showRoots() {
            val roots = storageRoots()
            AlertDialog.Builder(activity)
                .setTitle("Storage")
                .setItems(roots.map { it.absolutePath }.toTypedArray()) { _, which ->
                    dir = roots[which]
                    show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        private fun askNewFolder() {
            val input = EditText(activity)
            AlertDialog.Builder(activity)
                .setTitle(R.string.new_folder)
                .setView(input)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        val created = File(dir, name)
                        if (created.isDirectory || created.mkdirs()) dir = created
                    }
                    show()
                }
                .setNegativeButton(android.R.string.cancel) { _, _ -> show() }
                .show()
        }

        /** Primary storage plus SD cards / USB drives (derived from the app-specific dirs). */
        private fun storageRoots(): List<File> {
            val roots = linkedSetOf(Environment.getExternalStorageDirectory())
            for (appDir in activity.getExternalFilesDirs(null)) {
                val path = appDir?.absolutePath ?: continue
                val idx = path.indexOf("/Android/data/")
                if (idx > 0) roots += File(path.substring(0, idx))
            }
            return roots.toList()
        }

        private fun formatSize(bytes: Long): String {
            val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < units.size - 1) { value /= 1024; unit++ }
            return if (unit == 0) "$bytes B" else String.format("%.1f %s", value, units[unit])
        }
    }

    companion object {
        private const val APP_SOURCE_URL = "https://github.com/onesixromcom/innoextract"
        private const val UI_FLUSH_MS = 150L
        private const val MAX_LOG_CHARS = 400_000
        private const val REQUEST_STORAGE = 1
        private const val PREF_INSTALLER = "installer"
        private const val PREF_OUTPUT = "output"
    }
}
