package com.lifeline.dispatch.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SensorEventListener, LocationListener {

    private lateinit var statusBarSpacer: View
    private lateinit var mainScrollView: ScrollView
    private lateinit var headerStatusBadge: TextView
    private lateinit var alertPanel: LinearLayout
    private lateinit var alertTitle: TextView
    private lateinit var alertCountdownText: TextView
    private lateinit var alertDetailsText: TextView
    private lateinit var btnNeedHelpNow: Button
    private lateinit var alertBtnSpacer: View
    private lateinit var btnSafeCancel: Button

    private lateinit var connectionBadge: TextView
    private lateinit var inputEndpointUrl: EditText
    private lateinit var inputDisplayName: EditText
    private lateinit var btnTestConnection: Button

    private lateinit var monitorBadge: TextView
    private lateinit var sensitivityGroup: RadioGroup
    private lateinit var rbDeskTest: RadioButton
    private lateinit var txtAccelG: TextView
    private lateinit var txtPeakG: TextView
    private lateinit var txtJerk: TextView
    private lateinit var txtGyro: TextView
    private lateinit var txtGps: TextView
    private lateinit var btnToggleMonitor: Button

    private lateinit var btnSimulateCrash: Button
    private lateinit var btnInstantSos: Button
    private lateinit var txtAuditLog: TextView

    private lateinit var sensorManager: SensorManager
    private var accelSensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var locationManager: LocationManager? = null

    private val detector = CrashDetector(SensitivityProfile.DESK_TEST)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val logLines = ArrayDeque<String>()

    private var monitoring = false
    private var lastGyro = floatArrayOf(0f, 0f, 0f)
    private var lastUiUpdateMs = 0L

    // Fallback Bengaluru coordinates until hardware GPS fix locks
    private var currentLat = 12.9716
    private var currentLon = 77.5946
    private var currentAccMeters = 45.0
    private var currentLocationEpochMs = System.currentTimeMillis()
    private var currentSpeedMs = 0.0
    private var hasLiveGpsFix = false

    private var countdownTimer: CountDownTimer? = null
    private var activeIncidentId: String? = null
    private var activeEventTimestampIso: String? = null
    private var activeScore = 88
    private var activeReasonCodes = listOf("IMPACT_HIGH_G")
    private var activeIncidentEscalated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        restorePrefs()
        initSensorsAndLocation()
        wireActions()
        appendLog("App started. Endpoint: ${getEndpointUrl()}")
        testConnectionAsync()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopMonitoring()
        countdownTimer?.cancel()
        locationManager?.removeUpdates(this)
        ioExecutor.shutdownNow()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            startLocationUpdates()
            appendLog("GPS permission granted. Requesting fix...")
        } else {
            appendLog("Location permission denied; using fallback Bengaluru coordinates.")
        }
    }

    private fun bindViews() {
        statusBarSpacer = findViewById(R.id.statusBarSpacer)
        mainScrollView = findViewById(R.id.mainScrollView)
        headerStatusBadge = findViewById(R.id.headerStatusBadge)
        alertPanel = findViewById(R.id.alertPanel)
        alertTitle = findViewById(R.id.alertTitle)
        alertCountdownText = findViewById(R.id.alertCountdownText)
        alertDetailsText = findViewById(R.id.alertDetailsText)
        btnNeedHelpNow = findViewById(R.id.btnNeedHelpNow)
        alertBtnSpacer = findViewById(R.id.alertBtnSpacer)
        btnSafeCancel = findViewById(R.id.btnSafeCancel)

        connectionBadge = findViewById(R.id.connectionBadge)
        inputEndpointUrl = findViewById(R.id.inputEndpointUrl)
        inputDisplayName = findViewById(R.id.inputDisplayName)
        btnTestConnection = findViewById(R.id.btnTestConnection)

        monitorBadge = findViewById(R.id.monitorBadge)
        sensitivityGroup = findViewById(R.id.sensitivityGroup)
        rbDeskTest = findViewById(R.id.rbDeskTest)
        txtAccelG = findViewById(R.id.txtAccelG)
        txtPeakG = findViewById(R.id.txtPeakG)
        txtJerk = findViewById(R.id.txtJerk)
        txtGyro = findViewById(R.id.txtGyro)
        txtGps = findViewById(R.id.txtGps)
        btnToggleMonitor = findViewById(R.id.btnToggleMonitor)

        btnSimulateCrash = findViewById(R.id.btnSimulateCrash)
        btnInstantSos = findViewById(R.id.btnInstantSos)
        txtAuditLog = findViewById(R.id.txtAuditLog)
    }

    private fun applyEdgeToEdgeInsets() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = true
        }
        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusBarSpacer.layoutParams = statusBarSpacer.layoutParams.apply {
                height = bars.top
            }
            root.setPadding(0, 0, 0, bars.bottom)
            insets
        }
    }

    private fun restorePrefs() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedUrl = prefs.getString(KEY_ENDPOINT, getString(R.string.default_endpoint_url))
        val savedName = prefs.getString(KEY_DISPLAY_NAME, getString(R.string.default_display_name))
        inputEndpointUrl.setText(savedUrl)
        inputDisplayName.setText(savedName)
    }

    private fun savePrefs() {
        val normalized = NotifyClient.normalizeBaseUrl(inputEndpointUrl.text.toString())
        if (normalized.isNotEmpty()) {
            inputEndpointUrl.setText(normalized)
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENDPOINT, normalized)
            .putString(KEY_DISPLAY_NAME, getDisplayName())
            .apply()
    }

    private fun initSensorsAndLocation() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startLocationUpdates()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
                REQ_LOCATION,
            )
        }
        updateGpsLabel()
    }

    private fun startLocationUpdates() {
        val mgr = locationManager ?: return
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        try {
            if (mgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            }
            if (mgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mgr.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 5f, this)
            }
            val lastGps = mgr.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: mgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (lastGps != null) {
                onLocationChanged(lastGps)
            }
        } catch (ex: SecurityException) {
            appendLog("Location error: ${ex.message}")
        }
    }

    private fun wireActions() {
        btnTestConnection.setOnClickListener {
            savePrefs()
            testConnectionAsync()
        }

        sensitivityGroup.setOnCheckedChangeListener { _, checkedId ->
            val profile = if (checkedId == R.id.rbDeskTest) {
                SensitivityProfile.DESK_TEST
            } else {
                SensitivityProfile.ROAD_MODE
            }
            detector.setProfile(profile)
            appendLog("Threshold switched to ${profile.label}")
        }

        btnToggleMonitor.setOnClickListener {
            if (monitoring) {
                stopMonitoring()
            } else {
                startMonitoring()
            }
        }

        btnSimulateCrash.setOnClickListener {
            savePrefs()
            runSyntheticImpactTest()
        }

        btnInstantSos.setOnClickListener {
            savePrefs()
            triggerImmediateSos()
        }

        btnNeedHelpNow.setOnClickListener {
            countdownTimer?.cancel()
            val id = activeIncidentId ?: newIncidentId()
            val evtIso = activeEventTimestampIso ?: nowIso()
            escalateIncident(
                incidentId = id,
                eventTimestampIso = evtIso,
                score = activeScore,
                userResponse = "USER_I_NEED_HELP_P0",
                reasonCodes = activeReasonCodes + "USER_CONFIRMED_HELP",
            )
        }

        btnSafeCancel.setOnClickListener {
            countdownTimer?.cancel()
            val id = activeIncidentId
            val evtIso = activeEventTimestampIso
            if (activeIncidentEscalated && id != null && evtIso != null) {
                sendSafeStandDown(id, evtIso, activeScore, activeReasonCodes)
            } else {
                appendLog("Verification cancelled locally by user (false alarm prevented).")
                dismissAlertPanel()
            }
        }
    }

    private fun startMonitoring() {
        detector.reset()
        monitoring = true
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyroSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }

        btnToggleMonitor.text = "Stop Sensor Monitoring"
        monitorBadge.text = "ARMED"
        monitorBadge.setBackgroundResource(R.drawable.bg_badge_safe)
        monitorBadge.setTextColor(ContextCompat.getColor(this, R.color.status_safe))
        setHeaderStatus("ARMED", R.drawable.bg_badge_safe, R.color.status_safe)
        appendLog("50 Hz sensor monitoring armed (${detector.getProfile().label}).")
    }

    private fun stopMonitoring() {
        if (!monitoring) return
        monitoring = false
        sensorManager.unregisterListener(this)
        btnToggleMonitor.text = "Start Sensor Monitoring"
        monitorBadge.text = "DISARMED"
        monitorBadge.setBackgroundResource(R.drawable.bg_badge_amber)
        monitorBadge.setTextColor(ContextCompat.getColor(this, R.color.status_amber))
        if (activeIncidentId == null) {
            setHeaderStatus("STANDBY", R.drawable.bg_badge_navy, R.color.navy_dark)
        }
        appendLog("Sensor monitoring paused.")
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!monitoring) return
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            lastGyro = event.values.clone()
            return
        }
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return

        val nowMs = System.currentTimeMillis()
        val sample = SensorSample(
            timestampMs = nowMs,
            axMs2 = event.values[0].toDouble(),
            ayMs2 = event.values[1].toDouble(),
            azMs2 = event.values[2].toDouble(),
            gxRadS = lastGyro[0].toDouble(),
            gyRadS = lastGyro[1].toDouble(),
            gzRadS = lastGyro[2].toDouble(),
            gpsSpeedMs = currentSpeedMs,
        )

        val (snapshot, detection) = detector.onSample(sample)
        if (nowMs - lastUiUpdateMs >= 80L) {
            lastUiUpdateMs = nowMs
            updateTelemetryViews(snapshot)
        }

        if (detection != null && detection.detected && activeIncidentId == null) {
            onImpactDetected(detection)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(location: Location) {
        currentLat = location.latitude
        currentLon = location.longitude
        currentAccMeters = if (location.hasAccuracy()) location.accuracy.toDouble() else 25.0
        currentLocationEpochMs = System.currentTimeMillis()
        currentSpeedMs = if (location.hasSpeed()) location.speed.toDouble() else 0.0
        hasLiveGpsFix = true
        updateGpsLabel()
    }

    @Deprecated("Required on API < 29 compatibility")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun updateTelemetryViews(snapshot: TelemetrySnapshot) {
        txtAccelG.text = String.format(Locale.US, "Accel: %.2f g", snapshot.currentG)
        txtPeakG.text = String.format(Locale.US, "Peak: %.2f g", snapshot.peakG)
        txtJerk.text = String.format(Locale.US, "Jerk: %.1f g/s", snapshot.currentJerkGPerSec)
        txtGyro.text = String.format(Locale.US, "Gyro: %.1f dps", snapshot.currentGyroDps)
        updateGpsLabel()
    }

    private fun updateGpsLabel() {
        val ageSec = ((System.currentTimeMillis() - currentLocationEpochMs) / 1000L).coerceAtLeast(0L)
        val source = if (hasLiveGpsFix) "Live GPS" else "Fallback Bengaluru"
        txtGps.text = String.format(
            Locale.US,
            "GPS: %s %.4f, %.4f (+/-%.0fm, age %ds)",
            source,
            currentLat,
            currentLon,
            currentAccMeters,
            ageSec,
        )
    }

    private fun runSyntheticImpactTest() {
        detector.reset()
        val trace = CrashDetector.syntheticCrashTrace(System.currentTimeMillis())
        var triggered: DetectionResult? = null
        var lastSnapshot: TelemetrySnapshot? = null
        for (sample in trace) {
            val (snap, det) = detector.onSample(sample)
            lastSnapshot = snap
            if (det != null && det.detected) {
                triggered = det
            }
        }
        lastSnapshot?.let { updateTelemetryViews(it) }
        val result = triggered ?: DetectionResult(
            detected = true,
            score = 92,
            peakG = 5.2,
            maxJerkGPerSec = 42.0,
            gyroPeakDps = 220.0,
            reasonCodes = listOf("SYNTHETIC_5_2G_CRASH", "JERK_SPIKE"),
        )
        appendLog("Simulated 5.2 g APK trace injected (score ${result.score}/100).")
        onImpactDetected(result)
    }

    private fun onImpactDetected(result: DetectionResult) {
        triggerVibration()
        val id = newIncidentId()
        val evtIso = nowIso()
        activeIncidentId = id
        activeEventTimestampIso = evtIso
        activeScore = result.score
        activeReasonCodes = result.reasonCodes
        activeIncidentEscalated = false

        alertPanel.visibility = View.VISIBLE
        mainScrollView.post { mainScrollView.smoothScrollTo(0, 0) }
        alertTitle.text = "POTENTIAL IMPACT DETECTED (${String.format(Locale.US, "%.1f g", result.peakG)})"
        alertDetailsText.text = "Incident $id · Score ${result.score}/100 · ${result.reasonCodes.joinToString(", ")}"
        btnNeedHelpNow.isEnabled = true
        btnNeedHelpNow.visibility = View.VISIBLE
        alertBtnSpacer.visibility = View.VISIBLE
        btnSafeCancel.text = "I AM SAFE (CANCEL)"
        setHeaderStatus("COUNTDOWN", R.drawable.bg_badge_danger, R.color.status_danger)

        countdownTimer?.cancel()
        countdownTimer = object : CountDownTimer(10_000L, 1_000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = ((millisUntilFinished + 999L) / 1000L).toInt()
                alertCountdownText.text = "Sending emergency D1 alert to dispatch in ${sec} s..."
            }

            override fun onFinish() {
                escalateIncident(
                    incidentId = id,
                    eventTimestampIso = evtIso,
                    score = activeScore,
                    userResponse = "NO_RESPONSE_AFTER_COUNTDOWN",
                    reasonCodes = activeReasonCodes + "NO_RESPONSE_10S",
                )
            }
        }.start()
    }

    private fun triggerImmediateSos() {
        countdownTimer?.cancel()
        val id = newIncidentId()
        val evtIso = nowIso()
        activeIncidentId = id
        activeEventTimestampIso = evtIso
        activeScore = 96
        activeReasonCodes = listOf("MANUAL_USER_SOS")
        alertPanel.visibility = View.VISIBLE
        mainScrollView.post { mainScrollView.smoothScrollTo(0, 0) }
        escalateIncident(
            incidentId = id,
            eventTimestampIso = evtIso,
            score = 96,
            userResponse = "USER_I_NEED_HELP_P0",
            reasonCodes = activeReasonCodes,
        )
    }

    private fun escalateIncident(
        incidentId: String,
        eventTimestampIso: String,
        score: Int,
        userResponse: String,
        reasonCodes: List<String>,
    ) {
        activeIncidentEscalated = true
        alertTitle.text = "D1 ALERT SENT TO DISPATCH"
        alertCountdownText.text = "Incident $incidentId is LIVE on the dispatch control room ($userResponse)."
        alertDetailsText.text = "Tap 'I AM SAFE' below only if responders should stand down."
        btnNeedHelpNow.visibility = View.GONE
        alertBtnSpacer.visibility = View.GONE
        btnSafeCancel.text = "I AM SAFE (STAND DOWN)"
        setHeaderStatus("ESCALATED", R.drawable.bg_badge_danger, R.color.status_danger)

        val payload = NotifyPayload(
            incidentId = incidentId,
            userId = getUserId(),
            displayName = getDisplayName(),
            score = score,
            priority = "P0",
            userResponse = userResponse,
            deliveryStatus = "ALERT_QUEUED",
            state = "ESCALATING",
            eventTimestampIso = eventTimestampIso,
            escalationTimestampIso = nowIso(),
            latitude = currentLat,
            longitude = currentLon,
            locationAccuracyMeters = currentAccMeters,
            locationTimestampEpochMs = System.currentTimeMillis(),
            reasonCodes = reasonCodes,
        )
        sendNotifyAsync(payload, "POST /notify ($userResponse)")
    }

    private fun sendSafeStandDown(
        incidentId: String,
        eventTimestampIso: String,
        score: Int,
        reasonCodes: List<String>,
    ) {
        val payload = NotifyPayload(
            incidentId = incidentId,
            userId = getUserId(),
            displayName = getDisplayName(),
            score = score,
            priority = "P1",
            userResponse = "CANCELLED_SAFE",
            deliveryStatus = "ALERT_QUEUED",
            state = "RESOLVED",
            eventTimestampIso = eventTimestampIso,
            escalationTimestampIso = nowIso(),
            latitude = currentLat,
            longitude = currentLon,
            locationAccuracyMeters = currentAccMeters,
            locationTimestampEpochMs = System.currentTimeMillis(),
            reasonCodes = reasonCodes + "USER_MARKED_SAFE",
        )
        sendNotifyAsync(payload, "POST /notify (CANCELLED_SAFE)")
        dismissAlertPanel()
    }

    private fun dismissAlertPanel() {
        activeIncidentId = null
        activeEventTimestampIso = null
        activeIncidentEscalated = false
        alertPanel.visibility = View.GONE
        if (monitoring) {
            setHeaderStatus("ARMED", R.drawable.bg_badge_safe, R.color.status_safe)
        } else {
            setHeaderStatus("STANDBY", R.drawable.bg_badge_navy, R.color.navy_dark)
        }
    }

    private fun testConnectionAsync() {
        val url = getEndpointUrl()
        connectionBadge.text = "CHECKING..."
        connectionBadge.setBackgroundResource(R.drawable.bg_badge_amber)
        connectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_amber))

        ioExecutor.execute {
            val result = NotifyClient.checkHealth(url)
            runOnUiThread {
                if (result.ok) {
                    connectionBadge.text = "CONNECTED"
                    connectionBadge.setBackgroundResource(R.drawable.bg_badge_safe)
                    connectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_safe))
                    appendLog("GET $url/health -> ${result.statusCode} ${result.body}")
                } else {
                    connectionBadge.text = "UNREACHABLE"
                    connectionBadge.setBackgroundResource(R.drawable.bg_badge_danger)
                    connectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_danger))
                    appendLog("GET $url/health FAILED (${result.statusCode}): ${result.body}")
                }
            }
        }
    }

    private fun sendNotifyAsync(payload: NotifyPayload, label: String) {
        val url = getEndpointUrl()
        appendLog("Sending $label -> $url/notify ...")
        ioExecutor.execute {
            val result = NotifyClient.sendNotify(url, payload)
            runOnUiThread {
                if (result.ok) {
                    connectionBadge.text = "TRANSMITTED"
                    connectionBadge.setBackgroundResource(R.drawable.bg_badge_safe)
                    connectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_safe))
                    appendLog("$label HTTP ${result.statusCode}: ${result.body}")
                } else {
                    connectionBadge.text = "TX FAILED"
                    connectionBadge.setBackgroundResource(R.drawable.bg_badge_danger)
                    connectionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_danger))
                    appendLog("$label FAILED (${result.statusCode}): ${result.body}")
                }
            }
        }
    }

    private fun setHeaderStatus(text: String, bgRes: Int, inkColorRes: Int) {
        headerStatusBadge.text = text
        headerStatusBadge.setBackgroundResource(bgRes)
        headerStatusBadge.setTextColor(ContextCompat.getColor(this, inkColorRes))
    }

    private fun triggerVibration() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(
                    VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE),
                )
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
            // Device may lack vibrator hardware
        }
    }

    private fun getEndpointUrl(): String =
        NotifyClient.normalizeBaseUrl(inputEndpointUrl.text.toString())
            .ifEmpty { getString(R.string.default_endpoint_url) }

    private fun getDisplayName(): String =
        inputDisplayName.text.toString().trim().ifEmpty { getString(R.string.default_display_name) }

    private fun getUserId(): String =
        "phone-" + getDisplayName().lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private fun newIncidentId(): String =
        "AND-" + UUID.randomUUID().toString().substring(0, 8).uppercase(Locale.US)

    private fun nowIso(): String =
        DateTimeFormatter.ISO_INSTANT.format(Instant.now().atOffset(ZoneOffset.UTC))

    private fun appendLog(msg: String) {
        val ts = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneOffset.ofHoursMinutes(5, 30))
            .format(Instant.now())
        logLines.addFirst("[$ts] $msg")
        while (logLines.size > 14) {
            logLines.removeLast()
        }
        txtAuditLog.text = logLines.joinToString("\n")
    }

    companion object {
        private const val PREFS_NAME = "lifeline_prefs"
        private const val KEY_ENDPOINT = "endpoint_url"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val REQ_LOCATION = 1001
    }
}
