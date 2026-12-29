package com.maildock.android.push

import android.content.Context

interface PushTransport {
    val id: String
    val displayName: String
    fun isAvailable(context: Context): Boolean
    suspend fun start(context: Context)
    suspend fun stop(context: Context)
    fun statusSummary(): String
}
