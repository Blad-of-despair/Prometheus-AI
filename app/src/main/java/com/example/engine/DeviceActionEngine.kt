package com.example.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

sealed interface DeviceActionResult {
    data object NotACommand : DeviceActionResult
    data class Executed(
        val spokenConfirmation: String,
        val displayMessage: String
    ) : DeviceActionResult

    data class NeedsPermission(
        val permission: String,
        val spokenPrompt: String,
        val displayMessage: String
    ) : DeviceActionResult

    data class Failed(
        val spokenMessage: String,
        val displayMessage: String
    ) : DeviceActionResult
}

/**
 * Local offline Android device command engine:
 * 1. Phone calling by contact name ("call mom", "call Abhishek") or number ("call 9235073789").
 * 2. Opening installed Android apps by name ("open YouTube", "open Settings", "open WhatsApp").
 * 3. System controls:
 *    - Flashlight / Torch ON or OFF (CameraManager.setTorchMode, zero permissions, 100% offline).
 *    - Wi-Fi ON or OFF (direct toggle on Android 8-9 via WifiManager; Wi-Fi panel on Android 10+).
 *    - Location / GPS settings & current coarse location status/coordinates.
 */
object DeviceActionEngine {

    private const val TAG = "DeviceActionEngine"

    private val flashOnRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:(?:turn|switch|put)\\s+on\\s+(?:the\\s+)?(?:flash|flashlight|torch|flash\\s*light)|(?:turn|switch)\\s+(?:the\\s+)?(?:flash|flashlight|torch|flash\\s*light)\\s+on|(?:flash|flashlight|torch|flash\\s*light)\\s+on|enable\\s+(?:the\\s+)?(?:flash|flashlight|torch))$",
        option = RegexOption.IGNORE_CASE
    )

    private val flashOffRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:(?:turn|switch|put)\\s+off\\s+(?:the\\s+)?(?:flash|flashlight|torch|flash\\s*light)|(?:turn|switch)\\s+(?:the\\s+)?(?:flash|flashlight|torch|flash\\s*light)\\s+off|(?:flash|flashlight|torch|flash\\s*light)\\s+off|disable\\s+(?:the\\s+)?(?:flash|flashlight|torch))$",
        option = RegexOption.IGNORE_CASE
    )

    private val wifiOnRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:(?:turn|switch|put)\\s+on\\s+(?:the\\s+)?(?:wi-?fi|wifi)|(?:turn|switch)\\s+(?:the\\s+)?(?:wi-?fi|wifi)\\s+on|(?:wi-?fi|wifi)\\s+on|enable\\s+(?:the\\s+)?(?:wi-?fi|wifi))$",
        option = RegexOption.IGNORE_CASE
    )

    private val wifiOffRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:(?:turn|switch|put)\\s+off\\s+(?:the\\s+)?(?:wi-?fi|wifi)|(?:turn|switch)\\s+(?:the\\s+)?(?:wi-?fi|wifi)\\s+off|(?:wi-?fi|wifi)\\s+off|disable\\s+(?:the\\s+)?(?:wi-?fi|wifi))$",
        option = RegexOption.IGNORE_CASE
    )

    private val locationToggleRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:(?:turn|switch|put)\\s+(on|off)\\s+(?:the\\s+)?(?:location|gps)|(?:turn|switch)\\s+(?:the\\s+)?(?:location|gps)\\s+(on|off)|(?:location|gps)\\s+(on|off)|(enable|disable)\\s+(?:the\\s+)?(?:location|gps)|open\\s+(?:the\\s+)?(?:location|gps)(?:\\s+settings)?)$",
        option = RegexOption.IGNORE_CASE
    )

    private val locationQueryRegex = Regex(
        pattern = "^(?:where am i|what is my (?:current )?location|my (?:current )?location|check (?:my )?(?:location|gps)|get my location)$",
        option = RegexOption.IGNORE_CASE
    )

    private val callPrefixRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:make a call to|place a call to|give a call to|phone call to|call|dial|ring|phone)\\s+(.+)$",
        option = RegexOption.IGNORE_CASE
    )

    private val openAppRegex = Regex(
        pattern = "^(?:please\\s+|can you\\s+|could you\\s+)?(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$",
        option = RegexOption.IGNORE_CASE
    )

    private val spokenDigitMap = mapOf(
        "zero" to "0", "oh" to "0", "o" to "0",
        "one" to "1", "two" to "2", "to" to "2", "too" to "2",
        "three" to "3", "four" to "4", "for" to "4",
        "five" to "5", "six" to "6", "seven" to "7",
        "eight" to "8", "nine" to "9", "plus" to "+"
    )

    /**
     * Executes local Android device commands (Flashlight, Wi-Fi, Location, Phone Calls, Open App)
     * before sending a prompt to the cloud LLM. None of these actions require internet to execute.
     */
    fun tryExecuteCommand(context: Context, rawPrompt: String): DeviceActionResult {
        val cleaned = rawPrompt.trim().trimEnd('.', '!', '?')
        if (cleaned.isEmpty()) return DeviceActionResult.NotACommand

        // 1. Flashlight / Torch ON & OFF (zero permissions, 100% offline)
        if (flashOnRegex.matches(cleaned)) {
            return setFlashlight(context, enable = true)
        }
        if (flashOffRegex.matches(cleaned)) {
            return setFlashlight(context, enable = false)
        }

        // 2. Wi-Fi ON & OFF (direct on Android 8-9, system panel on Android 10+)
        if (wifiOnRegex.matches(cleaned)) {
            return setWifiEnabled(context, enable = true)
        }
        if (wifiOffRegex.matches(cleaned)) {
            return setWifiEnabled(context, enable = false)
        }

        // 3. Location / GPS toggle settings & location check
        locationToggleRegex.matchEntire(cleaned)?.let { match ->
            val actionWord = listOf(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4]
            ).firstOrNull { it.isNotBlank() }?.lowercase(Locale.US)
            return openLocationSettings(context, requestedAction = actionWord)
        }
        if (locationQueryRegex.matches(cleaned)) {
            return checkCurrentLocation(context)
        }

        // 4. Phone calling by contact name or phone number
        callPrefixRegex.matchEntire(cleaned)?.let { match ->
            val rawTarget = match.groupValues[1].trim()
            if (isLikelyCallTarget(rawTarget)) {
                return executeCallCommand(context, rawTarget)
            }
        }

        // 5. Opening installed Android apps by name (e.g., "open YouTube", "open Settings")
        openAppRegex.matchEntire(cleaned)?.let { match ->
            val rawAppQuery = match.groupValues[1].trim()
            if (isLikelyAppQuery(rawAppQuery)) {
                return executeOpenAppCommand(context, rawAppQuery)
            }
        }

        return DeviceActionResult.NotACommand
    }

    // --- System Controls: Flashlight, Wi-Fi, Location ---

    private fun setFlashlight(context: Context, enable: Boolean): DeviceActionResult {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return DeviceActionResult.Failed(
                    spokenMessage = "Camera flash service is unavailable on this device.",
                    displayMessage = "Camera service unavailable."
                )

            var chosenCameraId: String? = null
            for (cameraId in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(cameraId)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    chosenCameraId = cameraId
                    break
                }
                if (chosenCameraId == null) {
                    chosenCameraId = cameraId
                }
            }

            if (chosenCameraId == null) {
                return DeviceActionResult.Failed(
                    spokenMessage = "This device does not have a flashlight.",
                    displayMessage = "No camera flash hardware found."
                )
            }

            cameraManager.setTorchMode(chosenCameraId, enable)
            val stateWord = if (enable) "on" else "off"
            DeviceActionResult.Executed(
                spokenConfirmation = "Flashlight turned $stateWord.",
                displayMessage = "Flashlight turned $stateWord"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle flashlight enable=$enable", e)
            DeviceActionResult.Failed(
                spokenMessage = "Sorry, I couldn't change the flashlight right now.",
                displayMessage = "Flashlight error: ${e.localizedMessage ?: "Camera may be in use"}"
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun setWifiEnabled(context: Context, enable: Boolean): DeviceActionResult {
        val stateWord = if (enable) "on" else "off"

        // On Android 8 & 9 (API 26-28, including Samsung Galaxy J7 Max), direct Wi-Fi toggle works offline!
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return try {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wifiManager == null) {
                    DeviceActionResult.Failed(
                        spokenMessage = "Wi-Fi service is unavailable on this device.",
                        displayMessage = "Wi-Fi service unavailable."
                    )
                } else {
                    val ok = wifiManager.setWifiEnabled(enable)
                    if (ok) {
                        DeviceActionResult.Executed(
                            spokenConfirmation = "Wi-Fi turned $stateWord.",
                            displayMessage = "Wi-Fi turned $stateWord"
                        )
                    } else {
                        openWifiSettingsPanel(context, stateWord)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Direct Wi-Fi toggle failed", e)
                openWifiSettingsPanel(context, stateWord)
            }
        }

        // Android 10+ (API 29+) restricts direct Wi-Fi toggling; open instant Wi-Fi toggle panel.
        return openWifiSettingsPanel(context, stateWord)
    }

    private fun openWifiSettingsPanel(context: Context, stateWord: String): DeviceActionResult {
        val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return runCatching {
            context.startActivity(panelIntent)
            DeviceActionResult.Executed(
                spokenConfirmation = "Opening Wi-Fi settings to turn Wi-Fi $stateWord.",
                displayMessage = "Opened Wi-Fi settings (turn $stateWord)"
            )
        }.getOrElse {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                DeviceActionResult.Executed(
                    spokenConfirmation = "Opening Wi-Fi settings.",
                    displayMessage = "Opened Wi-Fi settings"
                )
            }.getOrElse {
                DeviceActionResult.Failed(
                    spokenMessage = "Sorry, I couldn't open Wi-Fi settings.",
                    displayMessage = "Could not open Wi-Fi settings."
                )
            }
        }
    }

    private fun openLocationSettings(context: Context, requestedAction: String?): DeviceActionResult {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val isLocationOn = if (lm != null) {
            runCatching {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        } else {
            false
        }

        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            context.startActivity(intent)
            val statusNote = if (isLocationOn) "currently on" else "currently off"
            val spoken = when (requestedAction) {
                "on", "enable" -> "Location is $statusNote. Opening Location settings so you can turn it on."
                "off", "disable" -> "Location is $statusNote. Opening Location settings so you can turn it off."
                else -> "Location is $statusNote. Opening Location settings."
            }
            DeviceActionResult.Executed(
                spokenConfirmation = spoken,
                displayMessage = "Opened Location settings (GPS is $statusNote)"
            )
        }.getOrElse {
            DeviceActionResult.Failed(
                spokenMessage = "Sorry, I couldn't open Location settings.",
                displayMessage = "Could not open Location settings."
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun checkCurrentLocation(context: Context): DeviceActionResult {
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCoarse) {
            return DeviceActionResult.NeedsPermission(
                permission = Manifest.permission.ACCESS_COARSE_LOCATION,
                spokenPrompt = "Please allow Location permission so I can check your location.",
                displayMessage = "Location permission is needed to read your current location. Allow Location in Android 8 Setup."
            )
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return DeviceActionResult.Failed(
                spokenMessage = "Location service is unavailable on this device.",
                displayMessage = "Location service unavailable."
            )

        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val netEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)

        if (!gpsEnabled && !netEnabled) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return DeviceActionResult.Executed(
                spokenConfirmation = "Location is currently turned off. I opened Location settings so you can turn it on.",
                displayMessage = "Location is OFF — opened Location settings"
            )
        }

        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        var bestLocation: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (bestLocation == null || loc.accuracy < bestLocation.accuracy) {
                bestLocation = loc
            }
        }

        return if (bestLocation != null) {
            val lat = String.format(Locale.US, "%.4f", bestLocation.latitude)
            val lon = String.format(Locale.US, "%.4f", bestLocation.longitude)
            DeviceActionResult.Executed(
                spokenConfirmation = "Location is on. Your approximate coordinates are latitude $lat, longitude $lon.",
                displayMessage = "Location ON • Lat: $lat, Lon: $lon (±${bestLocation.accuracy.toInt()}m)"
            )
        } else {
            DeviceActionResult.Executed(
                spokenConfirmation = "Location is turned on, but your phone does not have a recent GPS fix yet.",
                displayMessage = "Location ON • Waiting for GPS/network fix"
            )
        }
    }

    // --- Phone Calling (Contact Name or Number) ---

    private fun isLikelyCallTarget(target: String): Boolean {
        val lower = target.lowercase(Locale.US)
        if (lower.isBlank() || target.length > 64) return false
        val nonCallStarts = listOf("me ", "it ", "this ", "that ", "the ", "a ", "an ", "out ", "off ", "back later")
        if (nonCallStarts.any { lower.startsWith(it) }) return false
        return true
    }

    @SuppressLint("MissingPermission")
    private fun executeCallCommand(context: Context, rawTarget: String): DeviceActionResult {
        val directNumber = extractPhoneNumber(rawTarget)
        if (directNumber != null) {
            return placeOrDialNumber(
                context = context,
                displayLabel = directNumber,
                phoneNumber = directNumber
            )
        }

        val hasContactsPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasContactsPerm) {
            val msg = "Contacts permission is needed to find \"$rawTarget\". Allow Contacts in Android 8 Setup, or say the phone number directly."
            return DeviceActionResult.NeedsPermission(
                permission = Manifest.permission.READ_CONTACTS,
                spokenPrompt = "Please allow Contacts permission so I can call $rawTarget, or say the phone number directly.",
                displayMessage = msg
            )
        }

        val contact = findBestContactMatch(context, rawTarget)
            ?: return DeviceActionResult.Failed(
                spokenMessage = "I couldn't find a contact named $rawTarget with a phone number.",
                displayMessage = "No contact found matching \"$rawTarget\"."
            )

        return placeOrDialNumber(
            context = context,
            displayLabel = contact.first,
            phoneNumber = contact.second
        )
    }

    @SuppressLint("MissingPermission")
    private fun placeOrDialNumber(
        context: Context,
        displayLabel: String,
        phoneNumber: String
    ): DeviceActionResult {
        val sanitized = phoneNumber.replace(Regex("[^+0-9*#]"), "")
        if (sanitized.length < 3) {
            return DeviceActionResult.Failed(
                spokenMessage = "That phone number looks incomplete.",
                displayMessage = "Invalid phone number: $phoneNumber"
            )
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val telUri = Uri.parse("tel:${Uri.encode(sanitized)}")
        val callIntent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL, telUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(callIntent)
            if (hasCallPerm) {
                DeviceActionResult.Executed(
                    spokenConfirmation = "Calling $displayLabel.",
                    displayMessage = "Calling $displayLabel ($sanitized)"
                )
            } else {
                DeviceActionResult.Executed(
                    spokenConfirmation = "Opening dialer for $displayLabel.",
                    displayMessage = "Dialer opened for $displayLabel ($sanitized). Allow Direct Calling in Setup for instant hands-free dialing."
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initiate call to $sanitized", e)
            DeviceActionResult.Failed(
                spokenMessage = "Sorry, I couldn't open the phone app on this device.",
                displayMessage = "Call failed: ${e.localizedMessage ?: "No dialer app available"}"
            )
        }
    }

    private fun extractPhoneNumber(rawTarget: String): String? {
        val cleaned = rawTarget.trim()
        val digitCount = cleaned.count { it.isDigit() }
        val nonPhoneLetters = cleaned.count { it.isLetter() }
        if (digitCount >= 3 && nonPhoneLetters == 0) {
            val number = cleaned.replace(Regex("[^+0-9]"), "")
            return number.takeIf { it.length in 3..16 }
        }

        val tokens = cleaned.lowercase(Locale.US)
            .replace("-", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        if (tokens.size >= 3 && tokens.all { it in spokenDigitMap || it.all(Char::isDigit) }) {
            val combined = tokens.joinToString("") { tok -> spokenDigitMap[tok] ?: tok }
            if (combined.count { it.isDigit() } in 3..16) {
                return combined
            }
        }
        return null
    }

    private fun findBestContactMatch(context: Context, rawQuery: String): Pair<String, String>? {
        val normalizedQuery = normalizeForMatch(rawQuery)
        if (normalizedQuery.isBlank()) return null

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        var bestName: String? = null
        var bestNumber: String? = null
        var bestScore = 0

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (nameIdx < 0 || numIdx < 0) return null

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isBlank() || number.isBlank()) continue

                    val score = scoreMatch(normalizeForMatch(name), normalizedQuery)
                    if (score > bestScore) {
                        bestScore = score
                        bestName = name
                        bestNumber = number
                        if (score == 100) break
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Contacts query failed", e)
            return null
        }

        return if (bestName != null && bestNumber != null && bestScore >= 40) {
            bestName!! to bestNumber!!
        } else {
            null
        }
    }

    // --- App Launching by Name ---

    private fun isLikelyAppQuery(query: String): Boolean {
        val lower = query.lowercase(Locale.US)
        if (lower.isBlank() || query.length > 48) return false
        val words = lower.split(Regex("\\s+"))
        if (words.size > 4) return false
        val excluded = setOf("a", "an", "my mind", "the door", "up", "source", "ai")
        if (lower in excluded) return false
        return true
    }

    @Suppress("DEPRECATION")
    private fun executeOpenAppCommand(context: Context, rawQuery: String): DeviceActionResult {
        val normalizedQuery = normalizeForMatch(rawQuery)
        if (normalizedQuery.isBlank()) return DeviceActionResult.NotACommand

        val systemIntent: Pair<String, Intent>? = when (normalizedQuery) {
            "settings", "device settings", "phone settings" ->
                "Settings" to Intent(Settings.ACTION_SETTINGS)
            "wifi", "wi fi", "wifi settings", "wi fi settings" ->
                "Wi-Fi Settings" to Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth", "bluetooth settings" ->
                "Bluetooth Settings" to Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "location", "gps", "location settings", "gps settings" ->
                "Location Settings" to Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "camera" ->
                "Camera" to Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "dialer", "phone" ->
                "Phone" to Intent(Intent.ACTION_DIAL)
            else -> null
        }

        // First search all installed launchable apps
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchableApps = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())

        var bestLabel: String? = null
        var bestPackage: String? = null
        var bestScore = 0

        for (resolveInfo in launchableApps) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            val label = resolveInfo.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isBlank()) continue

            val normLabel = normalizeForMatch(label)
            val normPkg = pkg.lowercase(Locale.US)
            var score = scoreMatch(normLabel, normalizedQuery)
            if (score == 0 && normalizedQuery.length >= 4 && normPkg.contains(normalizedQuery.replace(" ", ""))) {
                score = 45
            }
            if (score > bestScore) {
                bestScore = score
                bestLabel = label
                bestPackage = pkg
                if (score == 100) break
            }
        }

        if (bestPackage != null && bestLabel != null && bestScore >= 50) {
            val launchIntent = pm.getLaunchIntentForPackage(bestPackage)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    context.startActivity(launchIntent)
                    DeviceActionResult.Executed(
                        spokenConfirmation = "Opening $bestLabel.",
                        displayMessage = "Opening $bestLabel"
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to launch $bestPackage", e)
                    DeviceActionResult.Failed(
                        spokenMessage = "I found $bestLabel, but couldn't open it right now.",
                        displayMessage = "Could not launch $bestLabel: ${e.localizedMessage}"
                    )
                }
            }
        }

        // Fallback to built-in system intent if matched (e.g., Settings, Wi-Fi, Location, Camera)
        if (systemIntent != null) {
            val (label, intent) = systemIntent
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(intent)
                DeviceActionResult.Executed(
                    spokenConfirmation = "Opening $label.",
                    displayMessage = "Opening $label"
                )
            }.getOrElse {
                DeviceActionResult.Failed(
                    spokenMessage = "Sorry, I couldn't open $label.",
                    displayMessage = "Could not open $label."
                )
            }
        }

        return DeviceActionResult.NotACommand
    }

    private fun scoreMatch(candidateNormalized: String, queryNormalized: String): Int {
        if (candidateNormalized == queryNormalized) return 100
        if (candidateNormalized.startsWith(queryNormalized)) return 85
        val candidateWords = candidateNormalized.split(" ")
        if (candidateWords.any { it == queryNormalized }) return 80
        if (candidateWords.any { it.startsWith(queryNormalized) }) return 70
        if (candidateNormalized.contains(queryNormalized)) return 60
        if (queryNormalized.length >= 4 && queryNormalized.contains(candidateNormalized) && candidateNormalized.length >= 3) {
            return 50
        }
        return 0
    }

    private fun normalizeForMatch(input: String): String {
        return input.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9+\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
