package io.nekohasekai.sfa.bg

import android.os.BadParcelableException
import android.os.Build
import android.os.IBinder
import android.os.NetworkOnMainThreadException

internal inline fun marshalBinderTransaction(flags: Int, transaction: () -> Boolean): Boolean {
    if (flags and IBinder.FLAG_ONEWAY != 0) return transaction()
    return try {
        transaction()
    } catch (e: Exception) {
        when (e) {
            is SecurityException, is BadParcelableException, is IllegalArgumentException,
            is NullPointerException, is IllegalStateException, is NetworkOnMainThreadException,
            is UnsupportedOperationException,
            -> throw e
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && e.javaClass.name == "android.os.ServiceSpecificException") throw e
        throw IllegalStateException(e.message ?: e.toString(), e)
    }
}
