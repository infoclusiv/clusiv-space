package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.receiver.BatteryReceiver

class BatteryWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        BatteryReceiver.checkBatteryAndNotify(applicationContext)
        return Result.success()
    }
}
