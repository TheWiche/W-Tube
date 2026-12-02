package com.wtube.lite.adblock

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Thread-safe JNI wrapper around the native adblock-rust engine (libwtube_adblock.so).
 */
class AdblockRustEngine(initialRules: String) {
    private val lock = ReentrantReadWriteLock()
    private var nativePtr: Long = 0L

    init {
        System.loadLibrary("wtube_adblock")
        nativePtr = nativeCreate(initialRules)
    }

    fun reloadRules(rawRules: String) {
        val newPtr = nativeCreate(rawRules)
        if (newPtr == 0L) return
        val oldPtr: Long
        lock.write {
            oldPtr = nativePtr
            nativePtr = newPtr
        }
        if (oldPtr != 0L) {
            nativeDestroy(oldPtr)
        }
    }

    fun shouldBlock(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String
    ): Boolean {
        return lock.read {
            if (nativePtr == 0L) {
                false
            } else {
                nativeShouldBlock(nativePtr, url, sourceUrl, requestType, method)
            }
        }
    }

    fun cosmeticCssFor(url: String): String {
        return lock.read {
            if (nativePtr == 0L) {
                ""
            } else {
                nativeCosmeticCss(nativePtr, url).orEmpty()
            }
        }
    }

    fun ruleCount(): Long {
        return lock.read {
            if (nativePtr == 0L) 0L else nativeRuleCount(nativePtr)
        }
    }

    fun destroy() {
        val ptrToFree: Long
        lock.write {
            ptrToFree = nativePtr
            nativePtr = 0L
        }
        if (ptrToFree != 0L) {
            nativeDestroy(ptrToFree)
        }
    }

    private external fun nativeCreate(rawRules: String): Long
    private external fun nativeShouldBlock(
        ptr: Long,
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String
    ): Boolean

    private external fun nativeCosmeticCss(ptr: Long, url: String): String?
    private external fun nativeRuleCount(ptr: Long): Long
    private external fun nativeDestroy(ptr: Long)
}
