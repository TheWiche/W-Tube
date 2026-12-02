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
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * Manages automatic installation, activation, and verification of the built-in
 * uBlock Origin WebExtension and the lightweight W-Tube AdGuard Companion inside GeckoView.
 */
class WebExtensionManager(
    private val runtime: GeckoRuntime
) {
    private val _status = MutableStateFlow<ExtensionStatus>(ExtensionStatus.Initializing)
    val status: StateFlow<ExtensionStatus> = _status.asStateFlow()

    init {
        configurePromptDelegate()
    }

    /**
     * Installs or verifies both built-in ad-blocking extensions before loading YouTube
     * so network JSON ad-stripping and filter lists are active from the very first request.
     */
    fun ensureUBlockOrigin(onComplete: ((ExtensionStatus) -> Unit)? = null) {
        _status.value = ExtensionStatus.Initializing
        val controller = runtime.webExtensionController

        val companionResult = controller.ensureBuiltIn(
            AppConfig.COMPANION_BUILTIN_URI,
            AppConfig.COMPANION_EXTENSION_ID
        ).then(
            { ext ->
                if (ext != null && !ext.metaData.enabled) {
                    controller.enable(ext, WebExtensionController.EnableSource.APP)
                } else {
                    GeckoResult.fromValue(ext)
                }
            },
            { error ->
                Log.w(TAG, "Non-fatal error ensuring companion extension", error)
                GeckoResult.fromValue(null)
            }
        )

        val ublockResult = controller.ensureBuiltIn(
            AppConfig.UBLOCK_BUILTIN_URI,
            AppConfig.UBLOCK_EXTENSION_ID
        ).then(
            { ext ->
                if (ext != null && !ext.metaData.enabled) {
                    controller.enable(ext, WebExtensionController.EnableSource.APP)
                } else {
                    GeckoResult.fromValue(ext)
                }
            },
            { error ->
                GeckoResult.fromException(error)
            }
        )

        GeckoResult.allOf(companionResult, ublockResult).accept(
            { results ->
                val companionExt = results?.getOrNull(0)
                if (companionExt != null) {
                    Log.i(TAG, "W-Tube AdGuard Companion active: v${companionExt.metaData.version}")
                }
                val extension = results?.getOrNull(1)
                if (extension == null) {
                    val err = ExtensionStatus.Error("GeckoView no devolvió la instancia de uBlock Origin")
                    _status.value = err
                    onComplete?.invoke(err)
                    return@accept
                }
                val active = ExtensionStatus.Active(
                    id = extension.id,
                    version = extension.metaData.version.ifBlank { BuildConfig.UBLOCK_VERSION },
                    isBuiltIn = extension.isBuiltIn
                )
                Log.i(TAG, "uBlock Origin active: v${active.version} (builtIn=${active.isBuiltIn})")
                _status.value = active
                onComplete?.invoke(active)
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
     * work seamlessly for uBlock Origin and the companion extension.
     */
    fun setActiveSession(session: GeckoSession, active: Boolean) {
        runtime.webExtensionController.setTabActive(session, active)
    }

    private fun isBundledExtension(extensionId: String?): Boolean {
        return extensionId == AppConfig.UBLOCK_EXTENSION_ID ||
            extensionId == AppConfig.COMPANION_EXTENSION_ID
    }

    private fun configurePromptDelegate() {
        runtime.webExtensionController.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<out String>,
                origins: Array<out String>,
                dataCollectionPermissions: Array<out String>
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val allowed = isBundledExtension(extension.id)
                return GeckoResult.fromValue(
                    WebExtension.PermissionPromptResponse(allowed, false, false)
                )
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<out String>,
                newOrigins: Array<out String>,
                newDataCollectionPermissions: Array<out String>
            ): GeckoResult<AllowOrDeny> {
                val decision = if (isBundledExtension(extension.id)) {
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
                val decision = if (isBundledExtension(extension.id)) {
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
