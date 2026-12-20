package com.example.data.sync

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.data.model.CollectionRecord
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.example.BuildConfig
import com.example.util.DateFormatters
import java.util.Locale
import java.util.UUID

data class CloudSyncStatus(
    val isOnline: Boolean = true,
    val isSyncing: Boolean = false,
    val pendingUploads: Int = 0,
    val lastSyncMessage: String = "Ready"
)

enum class DeviceApprovalStatus {
    CHECKING,
    NEEDS_REGISTRATION,
    PENDING,
    APPROVED,
    BLOCKED
}

data class DeviceApprovalState(
    val status: DeviceApprovalStatus = DeviceApprovalStatus.CHECKING,
    val deviceId: String = "",
    val deviceCode: String = "",
    val deviceModel: String = "",
    val workerName: String = "",
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null
)

class FirestoreSyncManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val firestore: FirebaseFirestore

    private val _syncStatus = MutableStateFlow(CloudSyncStatus())
    val syncStatus: StateFlow<CloudSyncStatus> = _syncStatus.asStateFlow()

    private val deviceId: String = resolveDeviceId()
    private val deviceCode: String = "HW-${deviceId.removePrefix("dev_").takeLast(4).uppercase(Locale.US)}"
    private val deviceModel: String = resolveDeviceModel()

    private val _deviceApprovalState = MutableStateFlow(
        DeviceApprovalState(
            status = DeviceApprovalStatus.CHECKING,
            deviceId = deviceId,
            deviceCode = deviceCode,
            deviceModel = deviceModel,
            workerName = appContext
                .getSharedPreferences("horti_collector_prefs", Context.MODE_PRIVATE)
                .getString("collector_user_name", "") ?: ""
        )
    )
    val deviceApprovalState: StateFlow<DeviceApprovalState> = _deviceApprovalState.asStateFlow()

    @Volatile
    private var hasExistingDeviceDoc: Boolean = false
    @Volatile
    private var isDeviceListenerActive: Boolean = false
    private var deviceListener: ListenerRegistration? = null

    private val scope = CoroutineScope(Dispatchers.IO)

    init {
        // Configure Firestore with a compact 20MB offline cache friendly to low-storage devices
        val settings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(
                PersistentCacheSettings.newBuilder()
                    .setSizeBytes(20L * 1024L * 1024L)
                    .build()
            )
            .build()

        firestore = FirebaseFirestore.getInstance()
        firestore.firestoreSettings = settings

        // Monitor internet connectivity
        monitorConnectivity()

        // Monitor pending writes via snapshot metadata
        monitorPendingWrites()

        // Monitor device approval status in real time
        monitorDeviceApproval()
    }

    @SuppressLint("HardwareIds")
    private fun resolveDeviceId(): String {
        val prefs = appContext.getSharedPreferences("horti_collector_prefs", Context.MODE_PRIVATE)
        val cached = prefs.getString("device_approval_id", null)
        if (!cached.isNullOrBlank()) return cached

        val androidId = try {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }

        val resolved = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "dev_${androidId.lowercase(Locale.US)}"
        } else {
            "dev_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        }
        prefs.edit().putString("device_approval_id", resolved).apply()
        return resolved
    }

    private fun resolveDeviceModel(): String {
        val maker = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val raw = when {
            maker.isBlank() && model.isBlank() -> "Android Phone"
            model.lowercase(Locale.US).startsWith(maker.lowercase(Locale.US)) -> model
            else -> "$maker $model"
        }
        return raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    private fun formatApprovalError(error: Throwable?, fallback: String): String {
        val msg = error?.message.orEmpty()
        return if (msg.contains("PERMISSION_DENIED", ignoreCase = true)) {
            "Permission denied on 'device_approvals'. Publish the updated Firestore Rules in Firebase Console, then tap Send again."
        } else {
            msg.ifBlank { fallback }
        }
    }

    private fun monitorDeviceApproval() {
        deviceListener?.remove()
        isDeviceListenerActive = true
        deviceListener = firestore.collection("device_approvals")
            .document(deviceId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    isDeviceListenerActive = false
                    Log.w("FirestoreSync", "Device approval listener error: ${error.message}")
                    if (_deviceApprovalState.value.status == DeviceApprovalStatus.CHECKING) {
                        _deviceApprovalState.value = _deviceApprovalState.value.copy(
                            status = DeviceApprovalStatus.NEEDS_REGISTRATION,
                            isSubmitting = false,
                            errorMessage = formatApprovalError(error, "Unable to check device access")
                        )
                    }
                    return@addSnapshotListener
                }

                if (snapshot == null || !snapshot.exists()) {
                    hasExistingDeviceDoc = false
                    _deviceApprovalState.value = _deviceApprovalState.value.copy(
                        status = DeviceApprovalStatus.NEEDS_REGISTRATION,
                        isSubmitting = false,
                        errorMessage = null
                    )
                    return@addSnapshotListener
                }

                hasExistingDeviceDoc = true
                val rawStatus = (snapshot.getString("status") ?: snapshot.getString("Status") ?: "pending")
                    .trim()
                    .lowercase(Locale.US)
                val mappedStatus = when (rawStatus) {
                    "approved" -> DeviceApprovalStatus.APPROVED
                    "blocked", "rejected", "revoked" -> DeviceApprovalStatus.BLOCKED
                    else -> DeviceApprovalStatus.PENDING
                }
                val remoteWorkerName = (snapshot.getString("workerName")
                    ?: snapshot.getString("WorkerName")
                    ?: snapshot.getString("loggedBy")
                    ?: _deviceApprovalState.value.workerName)

                _deviceApprovalState.value = _deviceApprovalState.value.copy(
                    status = mappedStatus,
                    workerName = remoteWorkerName,
                    isSubmitting = false,
                    errorMessage = null
                )
            }
    }

    fun submitDeviceApprovalRequest(workerName: String) {
        val cleanName = workerName.trim()
        if (cleanName.length < 2) return

        _deviceApprovalState.value = _deviceApprovalState.value.copy(
            workerName = cleanName,
            isSubmitting = true,
            errorMessage = null
        )

        scope.launch {
            try {
                val docRef = firestore.collection("device_approvals").document(deviceId)
                if (hasExistingDeviceDoc) {
                    val updatePayload = hashMapOf<String, Any>(
                        "workerName" to cleanName,
                        "WorkerName" to cleanName,
                        "loggedBy" to cleanName,
                        "LoggedBy" to cleanName,
                        "deviceName" to deviceModel,
                        "DeviceName" to deviceModel,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    docRef.set(updatePayload, SetOptions.merge())
                        .addOnSuccessListener {
                            _deviceApprovalState.value = _deviceApprovalState.value.copy(isSubmitting = false)
                            if (!isDeviceListenerActive) monitorDeviceApproval()
                        }
                        .addOnFailureListener { e ->
                            _deviceApprovalState.value = _deviceApprovalState.value.copy(
                                isSubmitting = false,
                                errorMessage = formatApprovalError(e, "Failed to update request")
                            )
                        }
                } else {
                    val now = System.currentTimeMillis()
                    val data = hashMapOf(
                        "deviceId" to deviceId,
                        "deviceCode" to deviceCode,
                        "DeviceCode" to deviceCode,
                        "workerName" to cleanName,
                        "WorkerName" to cleanName,
                        "loggedBy" to cleanName,
                        "LoggedBy" to cleanName,
                        "deviceName" to deviceModel,
                        "DeviceName" to deviceModel,
                        "manufacturer" to Build.MANUFACTURER,
                        "model" to Build.MODEL,
                        "androidVersion" to Build.VERSION.RELEASE,
                        "status" to "pending",
                        "Status" to "pending",
                        "requestedAt" to now,
                        "timestamp" to now,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    docRef.set(data, SetOptions.merge())
                        .addOnSuccessListener {
                            hasExistingDeviceDoc = true
                            _deviceApprovalState.value = _deviceApprovalState.value.copy(
                                status = DeviceApprovalStatus.PENDING,
                                isSubmitting = false,
                                errorMessage = null
                            )
                            if (!isDeviceListenerActive) monitorDeviceApproval()
                        }
                        .addOnFailureListener { e ->
                            _deviceApprovalState.value = _deviceApprovalState.value.copy(
                                isSubmitting = false,
                                errorMessage = formatApprovalError(e, "Could not send request")
                            )
                        }
                }
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to submit device approval request", e)
                _deviceApprovalState.value = _deviceApprovalState.value.copy(
                    isSubmitting = false,
                    errorMessage = formatApprovalError(e, "Could not send request")
                )
            }
        }
    }

    fun updateDeviceWorkerName(workerName: String) {
        val cleanName = workerName.trim()
        if (cleanName.length < 2 || !hasExistingDeviceDoc) return
        scope.launch {
            try {
                val payload = hashMapOf<String, Any>(
                    "workerName" to cleanName,
                    "WorkerName" to cleanName,
                    "loggedBy" to cleanName,
                    "LoggedBy" to cleanName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                firestore.collection("device_approvals")
                    .document(deviceId)
                    .set(payload, SetOptions.merge())
            } catch (e: Exception) {
                Log.w("FirestoreSync", "Could not update worker name on device record: ${e.message}")
            }
        }
    }

    fun refreshDeviceApprovalStatus() {
        _deviceApprovalState.value = _deviceApprovalState.value.copy(isSubmitting = true, errorMessage = null)
        firestore.collection("device_approvals")
            .document(deviceId)
            .get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                if (snapshot == null || !snapshot.exists()) {
                    hasExistingDeviceDoc = false
                    _deviceApprovalState.value = _deviceApprovalState.value.copy(
                        status = DeviceApprovalStatus.NEEDS_REGISTRATION,
                        isSubmitting = false,
                        errorMessage = null
                    )
                } else {
                    hasExistingDeviceDoc = true
                    val rawStatus = (snapshot.getString("status") ?: snapshot.getString("Status") ?: "pending")
                        .trim()
                        .lowercase(Locale.US)
                    val mapped = when (rawStatus) {
                        "approved" -> DeviceApprovalStatus.APPROVED
                        "blocked", "rejected", "revoked" -> DeviceApprovalStatus.BLOCKED
                        else -> DeviceApprovalStatus.PENDING
                    }
                    _deviceApprovalState.value = _deviceApprovalState.value.copy(
                        status = mapped,
                        isSubmitting = false,
                        errorMessage = null
                    )
                }
                if (!isDeviceListenerActive) monitorDeviceApproval()
            }
            .addOnFailureListener { e ->
                _deviceApprovalState.value = _deviceApprovalState.value.copy(
                    isSubmitting = false,
                    errorMessage = if (e.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true) {
                        formatApprovalError(e, "Permission denied")
                    } else {
                        "Offline or unable to reach server. Will sync automatically when online."
                    }
                )
            }
    }

    fun logoutDevice() {
        hasExistingDeviceDoc = false
        _deviceApprovalState.value = _deviceApprovalState.value.copy(
            status = DeviceApprovalStatus.NEEDS_REGISTRATION,
            workerName = "",
            isSubmitting = false,
            errorMessage = null
        )
        scope.launch {
            try {
                firestore.collection("device_approvals")
                    .document(deviceId)
                    .delete()
                    .addOnFailureListener { e ->
                        Log.w("FirestoreSync", "Could not remove device approval record on logout: ${e.message}")
                    }
            } catch (e: Exception) {
                Log.w("FirestoreSync", "Logout cleanup warning: ${e.message}")
            }
        }
    }

    private fun monitorConnectivity() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        
        fun isCurrentlyConnected(): Boolean {
            val activeNet = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNet) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        _syncStatus.value = _syncStatus.value.copy(isOnline = isCurrentlyConnected())

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _syncStatus.value = _syncStatus.value.copy(
                            isOnline = true,
                            lastSyncMessage = "Online - Cloud Synced"
                        )
                    }

                    override fun onLost(network: Network) {
                        _syncStatus.value = _syncStatus.value.copy(
                            isOnline = false,
                            lastSyncMessage = "Offline Queue"
                        )
                    }
                })
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _syncStatus.value = _syncStatus.value.copy(
                            isOnline = true,
                            lastSyncMessage = "Online - Cloud Synced"
                        )
                    }

                    override fun onLost(network: Network) {
                        _syncStatus.value = _syncStatus.value.copy(
                            isOnline = false,
                            lastSyncMessage = "Offline Queue"
                        )
                    }
                })
            }
        } catch (e: Exception) {
            Log.w("FirestoreSync", "Network callback registration warning: ${e.message}")
        }
    }

    private fun monitorPendingWrites() {
        // Listen to waste_collections metadata to detect pending offline writes
        firestore.collection("waste_collections")
            .limit(1)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("FirestoreSync", "Snapshot listener warning: ${error.message}")
                    return@addSnapshotListener
                }
                val hasPending = snapshot?.metadata?.hasPendingWrites() == true
                _syncStatus.value = _syncStatus.value.copy(
                    pendingUploads = if (hasPending) 1 else 0,
                    isSyncing = hasPending && _syncStatus.value.isOnline
                )
            }
    }

    /**
     * Uploads or updates a collection record in Firestore.
     * Automatically completes instantaneously in local cache when offline,
     * and streams to Firestore cloud the moment connectivity is present.
     */
    fun syncRecord(record: CollectionRecord, loggedBy: String = "Staff Member") {
        scope.launch {
            try {
                val formattedTime = DateFormatters.formatTime(record.timestamp)

                val docId = "${record.dateString}_${record.houseType}_${record.houseNumber}"
                val statusText = if (record.isSegregated) "Segregated" else "Mixed Trash"
                val data = hashMapOf(
                    "House" to record.fullAddress,
                    "house" to record.fullAddress,
                    "address" to record.fullAddress,
                    "HouseNumber" to record.houseNumber,
                    "houseNumber" to record.houseNumber,
                    "HouseType" to record.houseType,
                    "houseType" to record.houseType,
                    "Status" to statusText,
                    "status" to statusText,
                    "isSegregated" to record.isSegregated,
                    "LoggedBy" to loggedBy,
                    "loggedBy" to loggedBy,
                    "collector" to loggedBy,
                    "worker" to loggedBy,
                    "Date" to record.dateString,
                    "date" to record.dateString,
                    "Time" to formattedTime,
                    "time" to formattedTime,
                    "Notes" to record.notes,
                    "notes" to record.notes,
                    "Colony" to "Horti Waste",
                    "colony" to "Horti Waste",
                    "timestamp" to record.timestamp,
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("waste_collections")
                    .document(docId)
                    .set(data, SetOptions.merge())
                    .addOnSuccessListener {
                        if (BuildConfig.DEBUG) Log.d("FirestoreSync", "Document queued/synced: $docId")
                    }
                    .addOnFailureListener { e ->
                        Log.w("FirestoreSync", "Firestore write error: ${e.message}")
                    }
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to sync record", e)
            }
        }
    }

    fun deleteRecord(record: CollectionRecord) {
        scope.launch {
            try {
                val docId = "${record.dateString}_${record.houseType}_${record.houseNumber}"
                firestore.collection("waste_collections").document(docId).delete()
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to delete record from cloud", e)
            }
        }
    }

    /**
     * Uploads/updates daily summary totals in a dedicated 'daily_summaries' collection in Firestore.
     */
    fun syncDailySummary(summary: com.example.data.model.DailySummary, loggedBy: String = "Staff Member") {
        scope.launch {
            try {
                val data = hashMapOf(
                    "Date" to summary.dateString,
                    "date" to summary.dateString,
                    "TotalVisited" to summary.totalHouses,
                    "totalVisited" to summary.totalHouses,
                    "totalHouses" to summary.totalHouses,
                    "visits" to summary.totalHouses,
                    "TotalSegregated" to summary.segregatedCount,
                    "totalSegregated" to summary.segregatedCount,
                    "segregatedCount" to summary.segregatedCount,
                    "separated" to summary.segregatedCount,
                    "TotalMixed" to summary.mixedCount,
                    "totalMixed" to summary.mixedCount,
                    "mixedCount" to summary.mixedCount,
                    "mixed" to summary.mixedCount,
                    "SegregationPercentage" to "${summary.segregationPercentage}%",
                    "segregationPercentage" to "${summary.segregationPercentage}%",
                    "percentage" to summary.segregationPercentage,
                    "LastUpdatedBy" to loggedBy,
                    "lastUpdatedBy" to loggedBy,
                    "loggedBy" to loggedBy,
                    "Colony" to "Horti Waste",
                    "colony" to "Horti Waste",
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("daily_summaries")
                    .document(summary.dateString)
                    .set(data, SetOptions.merge())
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to sync daily summary totals", e)
            }
        }
    }

    fun syncIncineratorRecord(record: com.example.data.model.IncineratorRecord, loggedBy: String = "Staff Member") {
        scope.launch {
            try {
                val formattedTime = DateFormatters.formatTime(record.timestamp)

                val docId = if (record.id != 0L) "batch_${record.id}" else "batch_${record.timestamp}"
                val data = hashMapOf(
                    "Date" to record.dateString,
                    "date" to record.dateString,
                    "Time" to formattedTime,
                    "time" to formattedTime,
                    "plasticKg" to record.plasticKg,
                    "PlasticKg" to record.plasticKg,
                    "plastic" to record.plasticKg,
                    "Plastic" to record.plasticKg,
                    "paperKg" to record.paperKg,
                    "PaperKg" to record.paperKg,
                    "paper" to record.paperKg,
                    "Paper" to record.paperKg,
                    "organicKg" to record.organicKg,
                    "OrganicKg" to record.organicKg,
                    "organic" to record.organicKg,
                    "Organic" to record.organicKg,
                    "landfillKg" to record.landfillKg,
                    "LandfillKg" to record.landfillKg,
                    "landfill" to record.landfillKg,
                    "Landfill" to record.landfillKg,
                    "combustibleKg" to record.combustibleKg,
                    "CombustibleKg" to record.combustibleKg,
                    "combustible" to record.combustibleKg,
                    "Combustible" to record.combustibleKg,
                    "TotalKg" to record.totalKg,
                    "totalKg" to record.totalKg,
                    "total" to record.totalKg,
                    "Total" to record.totalKg,
                    "LoggedBy" to loggedBy,
                    "loggedBy" to loggedBy,
                    "Notes" to record.notes,
                    "notes" to record.notes,
                    "timestamp" to record.timestamp,
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                firestore.collection("incinerator_batches")
                    .document(docId)
                    .set(data, SetOptions.merge())
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to sync incinerator record", e)
            }
        }
    }

    fun deleteIncineratorRecord(record: com.example.data.model.IncineratorRecord) {
        scope.launch {
            try {
                val docId = "batch_${record.id}"
                firestore.collection("incinerator_batches").document(docId).delete()
            } catch (e: Exception) {
                Log.e("FirestoreSync", "Failed to delete incinerator batch from cloud", e)
            }
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: FirestoreSyncManager? = null

        fun getInstance(context: Context): FirestoreSyncManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: FirestoreSyncManager(context).also { INSTANCE = it }
            }
        }
    }
}
