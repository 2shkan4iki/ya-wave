@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.yawave.app.auth

import com.yawave.app.network.HttpClientFactory
import com.yawave.app.sync.host.SessionTokenValidator
import kotlin.concurrent.Volatile
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSString
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.UIKit.UIApplication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private class IosTokenStorage : TokenStorage {
    private val serviceName: String =
        NSBundle.mainBundle.bundleIdentifier?.takeIf { it.isNotBlank() } ?: "com.yawave.app"
    private val sessionAccount = "yawave_oauth_session"
    private val deviceIdKey = "yawave_device_id"
    @Volatile
    private var cachedDeviceId: String? = null

    override fun getOrCreateDeviceId(): String {
        cachedDeviceId?.let { return it }
        val existing = NSUserDefaults.standardUserDefaults.stringForKey(deviceIdKey)
        if (!existing.isNullOrBlank() && existing.length == 32 && existing.all { it in '0'..'9' || it in 'a'..'f' }) {
            cachedDeviceId = existing
            return existing
        }
        val generated = SessionTokenValidator.generateToken(16)
        cachedDeviceId = generated
        NSUserDefaults.standardUserDefaults.setObject(generated, forKey = deviceIdKey)
        return generated
    }

    override fun loadSession(): AuthSession? {
        val keychainRaw = readKeychainString(sessionAccount)
        if (keychainRaw != null) {
            return runCatching {
                HttpClientFactory.json.decodeFromString<AuthSession>(keychainRaw)
            }.getOrNull()
        }

        // One-time migration from legacy NSUserDefaults storage
        val legacyRaw = NSUserDefaults.standardUserDefaults.stringForKey(sessionAccount) ?: return null
        val decoded = runCatching {
            HttpClientFactory.json.decodeFromString<AuthSession>(legacyRaw)
        }.getOrNull()
        if (decoded != null && writeKeychainString(sessionAccount, legacyRaw)) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(sessionAccount)
        }
        return decoded
    }

    override fun saveSession(session: AuthSession) {
        val raw = HttpClientFactory.json.encodeToString(AuthSession.serializer(), session)
        if (writeKeychainString(sessionAccount, raw)) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(sessionAccount)
        }
    }

    override fun clearSession() {
        deleteKeychainItem(sessionAccount)
        NSUserDefaults.standardUserDefaults.removeObjectForKey(sessionAccount)
    }

    private fun newBaseQuery(account: String): CFMutableDictionaryRef? {
        val dict = CFDictionaryCreateMutable(
            allocator = kCFAllocatorDefault,
            capacity = 0,
            keyCallBacks = kCFTypeDictionaryKeyCallBacks.ptr,
            valueCallBacks = kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: return null

        CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
        addRetainedObject(dict, kSecAttrService, serviceName)
        addRetainedObject(dict, kSecAttrAccount, account)
        return dict
    }

    private fun addRetainedObject(dict: CFMutableDictionaryRef, key: platform.CoreFoundation.CFStringRef?, value: Any) {
        val retained = CFBridgingRetain(value) ?: return
        try {
            CFDictionaryAddValue(dict, key, retained)
        } finally {
            CFRelease(retained)
        }
    }

    private fun readKeychainString(account: String): String? {
        val query = newBaseQuery(account) ?: return null
        return try {
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            memScoped {
                val result = alloc<CFTypeRefVar>()
                val status = SecItemCopyMatching(query, result.ptr)
                if (status != errSecSuccess) return null
                val data = CFBridgingRelease(result.value) as? NSData ?: return null
                NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
            }
        } finally {
            CFRelease(query)
        }
    }

    private fun writeKeychainString(account: String, value: String): Boolean {
        val nsData = NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding) ?: return false
        val addQuery = newBaseQuery(account) ?: return false
        val addStatus = try {
            addRetainedObject(addQuery, kSecValueData, nsData)
            CFDictionaryAddValue(addQuery, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            SecItemAdd(addQuery, null)
        } finally {
            CFRelease(addQuery)
        }
        if (addStatus == errSecSuccess) return true
        if (addStatus == errSecDuplicateItem) {
            val matchQuery = newBaseQuery(account) ?: return false
            val updateAttrs = CFDictionaryCreateMutable(
                allocator = kCFAllocatorDefault,
                capacity = 0,
                keyCallBacks = kCFTypeDictionaryKeyCallBacks.ptr,
                valueCallBacks = kCFTypeDictionaryValueCallBacks.ptr,
            )
            if (updateAttrs != null) {
                val updateStatus = try {
                    addRetainedObject(updateAttrs, kSecValueData, nsData)
                    CFDictionaryAddValue(updateAttrs, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                    SecItemUpdate(matchQuery, updateAttrs)
                } finally {
                    CFRelease(updateAttrs)
                    CFRelease(matchQuery)
                }
                if (updateStatus == errSecSuccess) return true
            } else {
                CFRelease(matchQuery)
            }
            // Fallback if existing item attributes prevent in-place update
            deleteKeychainItem(account)
            val retryQuery = newBaseQuery(account) ?: return false
            return try {
                addRetainedObject(retryQuery, kSecValueData, nsData)
                CFDictionaryAddValue(retryQuery, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                SecItemAdd(retryQuery, null) == errSecSuccess
            } finally {
                CFRelease(retryQuery)
            }
        }
        return false
    }

    private fun deleteKeychainItem(account: String) {
        val query = newBaseQuery(account) ?: return
        try {
            SecItemDelete(query)
        } finally {
            CFRelease(query)
        }
    }
}

actual fun createTokenStorage(): TokenStorage = IosTokenStorage()

actual fun openBrowserUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    val nsUrl = NSURL.URLWithString(trimmed) ?: return false
    val scheme = nsUrl.scheme?.lowercase() ?: return false
    if (scheme != "http" && scheme != "https") return false

    val openAction = {
        UIApplication.sharedApplication.openURL(
            nsUrl,
            options = emptyMap<Any?, Any?>(),
            completionHandler = null,
        )
    }
    if (NSThread.isMainThread) {
        openAction()
    } else {
        dispatch_async(dispatch_get_main_queue(), openAction)
    }
    return true
}

actual fun currentEpochSeconds(): Long = NSDate().timeIntervalSince1970.toLong()

actual fun currentEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
