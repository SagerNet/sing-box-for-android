package io.nekohasekai.sfa.bg

import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import android.system.ErrnoException
import androidx.annotation.RequiresApi
import io.nekohasekai.libbox.LocalDNSExchangeResult
import io.nekohasekai.libbox.LocalDNSLookupResult
import io.nekohasekai.libbox.LocalDNSTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object LocalResolver : LocalDNSTransport {
    private const val RCODE_NXDOMAIN = 3

    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @RequiresApi(Build.VERSION_CODES.Q)
    override suspend fun exchange(message: ByteArray): LocalDNSExchangeResult {
        val defaultNetwork = DefaultNetworkMonitor.defaultNetwork
            ?: error("missing default interface")
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            val callback =
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        if (!continuation.isActive) return
                        if (rcode == 0) {
                            continuation.resume(
                                LocalDNSExchangeResult(
                                    message = answer,
                                    rcode = 0,
                                    errno = 0,
                                ),
                            )
                        } else {
                            continuation.resume(
                                LocalDNSExchangeResult(
                                    message = ByteArray(0),
                                    rcode = rcode,
                                    errno = 0,
                                ),
                            )
                        }
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        if (!continuation.isActive) return
                        when (val cause = error.cause) {
                            is ErrnoException -> {
                                continuation.resume(
                                    LocalDNSExchangeResult(
                                        message = ByteArray(0),
                                        rcode = 0,
                                        errno = cause.errno,
                                    ),
                                )
                            }
                            else -> {
                                continuation.resumeWithException(error)
                            }
                        }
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

    override suspend fun lookup(network: String, domain: String): LocalDNSLookupResult {
        val defaultNetwork = DefaultNetworkMonitor.defaultNetwork
            ?: error("missing default interface")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                val callback =
                    object : DnsResolver.Callback<Collection<InetAddress>> {
                        override fun onAnswer(answer: Collection<InetAddress>, rcode: Int) {
                            if (!continuation.isActive) return
                            if (rcode == 0) {
                                @Suppress("UNCHECKED_CAST")
                                val addresses = (answer as Collection<InetAddress?>).mapNotNull { it?.hostAddress }
                                continuation.resume(
                                    LocalDNSLookupResult(
                                        addresses = addresses,
                                        rcode = 0,
                                        errno = 0,
                                    ),
                                )
                            } else {
                                continuation.resume(
                                    LocalDNSLookupResult(
                                        addresses = emptyList(),
                                        rcode = rcode,
                                        errno = 0,
                                    ),
                                )
                            }
                        }

                        override fun onError(error: DnsResolver.DnsException) {
                            if (!continuation.isActive) return
                            when (val cause = error.cause) {
                                is ErrnoException -> {
                                    continuation.resume(
                                        LocalDNSLookupResult(
                                            addresses = emptyList(),
                                            rcode = 0,
                                            errno = cause.errno,
                                        ),
                                    )
                                }
                                else -> {
                                    continuation.resumeWithException(error)
                                }
                            }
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
        }
        return suspendCancellableCoroutine { continuation ->
            Dispatchers.IO.asExecutor().execute {
                if (!continuation.isActive) return@execute
                try {
                    val answer = defaultNetwork.getAllByName(domain)
                    if (continuation.isActive) {
                        continuation.resume(
                            LocalDNSLookupResult(
                                addresses = answer.mapNotNull { it.hostAddress },
                                rcode = 0,
                                errno = 0,
                            ),
                        )
                    }
                } catch (_: UnknownHostException) {
                    if (continuation.isActive) {
                        continuation.resume(
                            LocalDNSLookupResult(
                                addresses = emptyList(),
                                rcode = RCODE_NXDOMAIN,
                                errno = 0,
                            ),
                        )
                    }
                } catch (e: Throwable) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }
            }
        }
    }
}
