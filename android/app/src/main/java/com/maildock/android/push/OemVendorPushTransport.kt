package com.maildock.android.push

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

interface OemVendorPushTransport : PushTransport {
    val brand: OemBrand
}

fun interface VendorPushProvider {
    fun create(context: Context, processor: PushPayloadProcessor): OemVendorPushTransport
}

object VendorPushRegistry {
    private val providers = CopyOnWriteArrayList<VendorPushProvider>()
    fun register(provider: VendorPushProvider) { providers.addIfAbsent(provider) }

    internal fun available(context: Context, brand: OemBrand, processor: PushPayloadProcessor) =
        providers.asSequence().map { it.create(context, processor) }
            .firstOrNull { it.brand == brand && it.isAvailable(context) }
}
