package io.nekohasekai.sfa.bg

import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import android.system.ErrnoException
import androidx.annotation.RequiresApi
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.sfa.ktx.tryResume
import io.nekohasekai.sfa.ktx.tryResumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import kotlin.coroutines.suspendCoroutine

object LocalResolver : LocalDNSTransport {
    private const val RCODE_NXDOMAIN = 3

    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun exchange(ctx: ExchangeContext?, message: ByteArray) {
        val context = requireNotNull(ctx)
        val defaultNetwork = DefaultNetworkMonitor.defaultNetwork ?: run {
            context.close()
            error("missing default interface")
        }
        val lock = Any()
        var closed = false
        try {
            runBlocking {
                suspendCoroutine { continuation ->
                    val signal = CancellationSignal()
                    context.onCancel {
                        signal.cancel()
                        continuation.tryResumeWithException(CancellationException())
                    }
                    val callback =
                        object : DnsResolver.Callback<ByteArray> {
                            override fun onAnswer(answer: ByteArray, rcode: Int) {
                                synchronized(lock) {
                                    if (closed) return
                                    if (rcode == 0) {
                                        context.rawSuccess(answer)
                                    } else {
                                        context.errorCode(rcode)
                                    }
                                }
                                continuation.tryResume(Unit)
                            }

                            override fun onError(error: DnsResolver.DnsException) {
                                when (val cause = error.cause) {
                                    is ErrnoException -> {
                                        synchronized(lock) {
                                            if (closed) return
                                            context.errnoCode(cause.errno)
                                        }
                                        continuation.tryResume(Unit)
                                        return
                                    }
                                }
                                continuation.tryResumeWithException(error)
                            }
                        }
                    DnsResolver.getInstance().rawQuery(
                        defaultNetwork,
                        message,
                        DnsResolver.FLAG_NO_RETRY,
                        Dispatchers.IO.asExecutor(),
                        signal,
                        callback,
                    )
                }
            }
        } finally {
            synchronized(lock) {
                closed = true
                context.close()
            }
        }
    }

    override fun lookup(ctx: ExchangeContext?, network: String, domain: String) {
        val context = requireNotNull(ctx)
        val defaultNetwork = DefaultNetworkMonitor.defaultNetwork ?: run {
            context.close()
            error("missing default interface")
        }
        val lock = Any()
        var closed = false
        try {
            runBlocking {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    suspendCoroutine { continuation ->
                        val signal = CancellationSignal()
                        context.onCancel {
                            signal.cancel()
                            continuation.tryResumeWithException(CancellationException())
                        }
                        val callback =
                            object : DnsResolver.Callback<Collection<InetAddress>> {
                                @Suppress("ThrowableNotThrown")
                                override fun onAnswer(answer: Collection<InetAddress>, rcode: Int) {
                                    synchronized(lock) {
                                        if (closed) return
                                        if (rcode == 0) {
                                            context.success(
                                                (answer as Collection<InetAddress?>).mapNotNull { it?.hostAddress }
                                                    .joinToString("\n"),
                                            )
                                        } else {
                                            context.errorCode(rcode)
                                        }
                                    }
                                    continuation.tryResume(Unit)
                                }

                                override fun onError(error: DnsResolver.DnsException) {
                                    when (val cause = error.cause) {
                                        is ErrnoException -> {
                                            synchronized(lock) {
                                                if (closed) return
                                                context.errnoCode(cause.errno)
                                            }
                                            continuation.tryResume(Unit)
                                            return
                                        }
                                    }
                                    continuation.tryResumeWithException(error)
                                }
                            }
                        val type =
                            when {
                                network.endsWith("4") -> DnsResolver.TYPE_A
                                network.endsWith("6") -> DnsResolver.TYPE_AAAA
                                else -> null
                            }
                        if (type != null) {
                            DnsResolver.getInstance().query(
                                defaultNetwork,
                                domain,
                                type,
                                DnsResolver.FLAG_NO_RETRY,
                                Dispatchers.IO.asExecutor(),
                                signal,
                                callback,
                            )
                        } else {
                            DnsResolver.getInstance().query(
                                defaultNetwork,
                                domain,
                                DnsResolver.FLAG_NO_RETRY,
                                Dispatchers.IO.asExecutor(),
                                signal,
                                callback,
                            )
                        }
                    }
                } else {
                    val answer =
                        try {
                            defaultNetwork.getAllByName(domain)
                        } catch (e: UnknownHostException) {
                            context.errorCode(RCODE_NXDOMAIN)
                            return@runBlocking
                        }
                    context.success(answer.mapNotNull { it.hostAddress }.joinToString("\n"))
                }
            }
        } finally {
            synchronized(lock) {
                closed = true
                context.close()
            }
        }
    }
}
