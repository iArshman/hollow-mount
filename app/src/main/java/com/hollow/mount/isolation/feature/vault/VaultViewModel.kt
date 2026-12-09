package com.hollow.mount.isolation.feature.vault

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hollow.mount.isolation.data.entity.VaultFileItem
import com.hollow.mount.isolation.data.repository.IsolationConfigRepository
import com.hollow.mount.isolation.data.repository.SettingsRepository
import com.hollow.mount.isolation.data.repository.VaultPreviewResult
import com.hollow.mount.isolation.data.repository.VaultRepository
import com.hollow.mount.isolation.pkg.InstalledAppInfo
import com.hollow.mount.isolation.util.onFailure
import com.hollow.mount.isolation.util.onSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class VaultViewModel(
    private val vaultRepository: VaultRepository,
    private val configRepository: IsolationConfigRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _previewDecryptedText = MutableStateFlow<Pair<String, String>?>(null)
    val previewDecryptedText: StateFlow<Pair<String, String>?> = _previewDecryptedText.asStateFlow()

    private val _previewDecryptedBitmap = MutableStateFlow<Pair<String, Bitmap>?>(null)
    val previewDecryptedBitmap: StateFlow<Pair<String, Bitmap>?> = _previewDecryptedBitmap.asStateFlow()

    private val _operationProgress = MutableStateFlow<Float?>(null)
    val operationProgress: StateFlow<Float?> = _operationProgress.asStateFlow()

    private val _isUnlocked = MutableStateFlow(
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(vaultRepository.context) &&
            com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isUnlocked()
    )
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _isPinSetup = MutableStateFlow(
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.isPinConfigured(vaultRepository.context)
    )
    val isPinSetup: StateFlow<Boolean> = _isPinSetup.asStateFlow()

    val vaultFiles: StateFlow<List<VaultFileItem>> = vaultRepository.vaultFiles.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val totalEncryptedBytes: StateFlow<Long> = vaultRepository.totalEncryptedBytes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val isolatedCount: StateFlow<Int> = configRepository.isolatedCount.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        0
    )

    val allInstalledApps: StateFlow<List<InstalledAppInfo>> = configRepository.allInstalledApps

    fun remainingCooldownSeconds(): Long =
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.getRemainingCooldownSeconds(
            vaultRepository.context,
            isAppLock = false
        )

    fun unlockWithPin(pin: String): Boolean {
        val success = com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.verifyAndUnlock(vaultRepository.context, pin)
        if (success) {
            _isUnlocked.value = true
        }
        return success
    }

    fun setupNewPin(pin: String) {
        if (pin.length < com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH) {
            settingsRepository.postStatusMessage("PIN / Password must be at least ${com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.MIN_PIN_LENGTH} characters.")
            return
        }
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.setPin(vaultRepository.context, pin)
        _isPinSetup.value = true
        _isUnlocked.value = true
        settingsRepository.postStatusMessage("Safe Folder PIN created. Key derived from PIN.")
    }

    fun lockVault() {
        com.hollow.mount.isolation.crypto.PasswordDerivedKeyProvider.lock()
        _isUnlocked.value = false
    }

    fun clearPreview() {
        _previewDecryptedText.value = null
        _previewDecryptedBitmap.value = null
    }

    fun addNote(fileName: String, content: String) {
        viewModelScope.launch {
            vaultRepository.addNote(fileName, content)
                .onSuccess { name -> settingsRepository.postStatusMessage("Saved encrypted note: $name") }
                .onFailure { err -> settingsRepository.postStatusMessage("Failed to save note: ${err.message}") }
        }
    }

    fun importFile(uri: Uri) {
        viewModelScope.launch {
            _operationProgress.value = 0f
            vaultRepository.importFile(uri) { progress ->
                _operationProgress.value = progress
            }
                .onSuccess { name -> settingsRepository.postStatusMessage("Encrypted $name to Safe Folder") }
                .onFailure { err -> settingsRepository.postStatusMessage("Encryption error: ${err.message}") }
            _operationProgress.value = null
        }
    }

    fun encryptLocalFileToLocker(
        file: File,
        deleteOriginal: Boolean = false
    ) {
        viewModelScope.launch {
            _operationProgress.value = 0f
            vaultRepository.encryptLocalFileToLocker(file, deleteOriginal) { progress ->
                _operationProgress.value = progress
            }
                .onSuccess { name -> settingsRepository.postStatusMessage("Locked $name in Safe Folder") }
                .onFailure { err -> settingsRepository.postStatusMessage("Failed to encrypt ${file.name}: ${err.message}") }
            _operationProgress.value = null
        }
    }

    fun exportFile(fileItem: VaultFileItem, destUri: Uri) {
        viewModelScope.launch {
            _operationProgress.value = 0f
            vaultRepository.exportFile(fileItem, destUri) { progress ->
                _operationProgress.value = progress
            }
                .onSuccess { name -> settingsRepository.postStatusMessage("Exported $name") }
                .onFailure { err -> settingsRepository.postStatusMessage("Export error: ${err.message}") }
            _operationProgress.value = null
        }
    }

    fun decryptVaultFileToWorkspace(fileItem: VaultFileItem) {
        decryptVaultFilesToWorkspace(listOf(fileItem))
    }

    fun decryptVaultFilesToWorkspace(items: List<VaultFileItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            var successCount = 0
            var lastError: String? = null
            items.forEachIndexed { idx, item ->
                _operationProgress.value = idx.toFloat() / items.size.coerceAtLeast(1)
                vaultRepository.decryptVaultFileToWorkspace(item) { progress ->
                    _operationProgress.value = (idx + progress) / items.size.coerceAtLeast(1)
                }
                    .onSuccess { successCount++ }
                    .onFailure { err -> lastError = err.message }
            }
            _operationProgress.value = null
            val msg = when {
                successCount == items.size && items.size == 1 ->
                    "Decrypted ${items.first().relativePath.substringAfterLast('/')} to Hollow Drive/Decrypted"
                successCount == items.size ->
                    "Decrypted $successCount items to Hollow Drive/Decrypted"
                successCount > 0 ->
                    "Decrypted $successCount of ${items.size} items (${lastError ?: "some failed"})"
                else -> "Decrypt failed: ${lastError ?: "Unknown error"}"
            }
            settingsRepository.postStatusMessage(msg)
        }
    }

    fun deleteVaultFile(fileItem: VaultFileItem) {
        deleteVaultFiles(listOf(fileItem))
    }

    fun deleteVaultFiles(items: List<VaultFileItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            var deleted = 0
            var lastError: String? = null
            for (item in items) {
                vaultRepository.deleteVaultFile(item, secureShred = true)
                    .onSuccess { deleted++ }
                    .onFailure { err -> lastError = err.message }
            }
            val msg = when {
                deleted == items.size && items.size == 1 ->
                    "Securely shredded ${items.first().relativePath.substringAfterLast('/')} from Safe Folder"
                deleted == items.size ->
                    "Securely shredded $deleted items from Safe Folder"
                deleted > 0 ->
                    "Shredded $deleted of ${items.size} items (${lastError ?: "some failed"})"
                else -> "Delete failed: ${lastError ?: "Unknown error"}"
            }
            settingsRepository.postStatusMessage(msg)
        }
    }

    fun decryptAndPreviewFile(fileItem: VaultFileItem) {
        viewModelScope.launch {
            vaultRepository.decryptAndPreviewFile(fileItem)
                .onSuccess { preview ->
                    when (preview) {
                        is VaultPreviewResult.ImagePreview -> {
                            _previewDecryptedBitmap.value = preview.title to preview.bitmap
                            _previewDecryptedText.value = null
                        }
                        is VaultPreviewResult.TextPreview -> {
                            _previewDecryptedText.value = preview.title to preview.content
                            _previewDecryptedBitmap.value = null
                        }
                    }
                }
                .onFailure { err ->
                    settingsRepository.postStatusMessage("Decryption failed: ${err.message}")
                }
        }
    }
}
