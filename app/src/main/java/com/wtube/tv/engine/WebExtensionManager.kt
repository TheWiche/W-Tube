package com.wtube.tv.engine

import android.util.Log
import com.wtube.tv.BuildConfig
import com.wtube.tv.config.AppConfig
import com.wtube.tv.ui.ExtensionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Manages automatic installation, activation, and verification of the built-in
 * uBlock Origin WebExtension inside GeckoView.
 *
 * Because ensureBuiltIn() installs from APK assets using uBlock's official ID
 * (uBlock0@raymondhill.net), Gecko persists filter lists, custom rules, and
 * extension IndexedDB storage across app restarts automatically.
 */
class WebExtensionManager(
    private val runtime: GeckoRuntime
) {
    private val _status = MutableStateFlow<ExtensionStatus>(ExtensionStatus.Initializing)
    val status: StateFlow<ExtensionStatus> = _status.asStateFlow()

    private var installedExtension: WebExtension? = null

    init {
        configurePromptDelegate()
    }

    /**
     * Installs or verifies uBlock Origin in the background without user prompts.
     */
    fun ensureUBlockOrigin(onComplete: ((ExtensionStatus) -> Unit)? = null) {
        _status.value = ExtensionStatus.Initializing
        val controller = runtime.webExtensionController

        controller.ensureBuiltIn(
            AppConfig.UBLOCK_BUILTIN_URI,
            AppConfig.UBLOCK_EXTENSION_ID
        ).accept(
            { extension ->
                if (extension == null) {
                    val err = ExtensionStatus.Error("GeckoView no devolvió la instancia de uBlock Origin")
                    _status.value = err
                    onComplete?.invoke(err)
                    return@accept
                }
                installedExtension = extension
                ensureExtensionEnabled(controller, extension, onComplete)
            },
            { error ->
                Log.e(TAG, "Error ensuring built-in uBlock Origin", error)
                val err = ExtensionStatus.Error(error?.message ?: "Error al cargar uBlock Origin")
                _status.value = err
                onComplete?.invoke(err)
            }
        )
    }

    /**
     * Queries GeckoView's live extension registry to confirm uBlock Origin is currently active.
     */
    fun refreshStatus(onResult: ((ExtensionStatus) -> Unit)? = null) {
        runtime.webExtensionController.list().accept(
            { extensions ->
                val ublock = extensions?.firstOrNull { it.id == AppConfig.UBLOCK_EXTENSION_ID }
                val newStatus = when {
                    ublock == null -> ExtensionStatus.Error("uBlock Origin no está registrado")
                    !ublock.metaData.enabled -> {
                        ExtensionStatus.Error("uBlock Origin está deshabilitado")
                    }
                    else -> {
                        installedExtension = ublock
                        ExtensionStatus.Active(
                            id = ublock.id,
                            version = ublock.metaData.version.ifBlank { BuildConfig.UBLOCK_VERSION },
                            isBuiltIn = ublock.isBuiltIn
                        )
                    }
                }
                _status.value = newStatus
                onResult?.invoke(newStatus)
            },
            { error ->
                Log.e(TAG, "Failed to list WebExtensions", error)
                val err = ExtensionStatus.Error(error?.message ?: "Error consultando extensiones")
                _status.value = err
                onResult?.invoke(err)
            }
        )
    }

    /**
     * Binds the active GeckoSession to the extension controller so tab-scoped APIs
     * (tabs.query, active tab state) work seamlessly for uBlock Origin.
     */
    fun setActiveSession(session: org.mozilla.geckoview.GeckoSession, active: Boolean) {
        runtime.webExtensionController.setTabActive(session, active)
    }

    private fun ensureExtensionEnabled(
        controller: WebExtensionController,
        extension: WebExtension,
        onComplete: ((ExtensionStatus) -> Unit)?
    ) {
        if (extension.metaData.enabled) {
            val active = ExtensionStatus.Active(
                id = extension.id,
                version = extension.metaData.version.ifBlank { BuildConfig.UBLOCK_VERSION },
                isBuiltIn = extension.isBuiltIn
            )
            Log.i(TAG, "uBlock Origin active: v${active.version} (builtIn=${active.isBuiltIn})")
            _status.value = active
            onComplete?.invoke(active)
            return
        }

        controller.enable(extension, WebExtensionController.EnableSource.APP).accept(
            { enabledExt ->
                val target = enabledExt ?: extension
                installedExtension = target
                val active = ExtensionStatus.Active(
                    id = target.id,
                    version = target.metaData.version.ifBlank { BuildConfig.UBLOCK_VERSION },
                    isBuiltIn = target.isBuiltIn
                )
                Log.i(TAG, "uBlock Origin enabled: v${active.version}")
                _status.value = active
                onComplete?.invoke(active)
            },
            { error ->
                Log.e(TAG, "Failed to enable uBlock Origin", error)
                val err = ExtensionStatus.Error(error?.message ?: "No se pudo habilitar uBlock Origin")
                _status.value = err
                onComplete?.invoke(err)
            }
        )
    }

    private fun configurePromptDelegate() {
        runtime.webExtensionController.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<out String>,
                origins: Array<out String>,
                dataCollectionPermissions: Array<out String>
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val isUBlock = extension.id == AppConfig.UBLOCK_EXTENSION_ID
                return GeckoResult.fromValue(
                    WebExtension.PermissionPromptResponse(isUBlock, false, false)
                )
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<out String>,
                newOrigins: Array<out String>,
                newDataCollectionPermissions: Array<out String>
            ): GeckoResult<AllowOrDeny> {
                val decision = if (extension.id == AppConfig.UBLOCK_EXTENSION_ID) {
                    AllowOrDeny.ALLOW
                } else {
                    AllowOrDeny.DENY
                }
                return GeckoResult.fromValue(decision)
            }

            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<out String>,
                origins: Array<out String>,
                dataCollectionPermissions: Array<out String>
            ): GeckoResult<AllowOrDeny> {
                val decision = if (extension.id == AppConfig.UBLOCK_EXTENSION_ID) {
                    AllowOrDeny.ALLOW
                } else {
                    AllowOrDeny.DENY
                }
                return GeckoResult.fromValue(decision)
            }
        }
    }

    companion object {
        private const val TAG = "WebExtensionManager"
    }
}
