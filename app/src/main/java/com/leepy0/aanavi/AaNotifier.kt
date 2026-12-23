package com.leepy0.aanavi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.leepy0.aanavi.car.NaviCarAppService

/**
 * 차 화면 추천 팝업. 본문은 1순위, 버튼 두 개는 2·3순위 목적지다.
 * 누르면 이 앱의 차 화면이 열리면서 바로 내비에 안내를 요청한다. 요청이 막히면 추천 목록이 남아 다시 고를 수 있다.
 */
object AaNotifier {
    const val EXTRA_PLACE = "place"
    private const val CHANNEL = "suggest"
    private const val ID = 1

    /** 팝업을 띄웠으면 true */
    fun post(ctx: Context): Boolean {
        val top = PlaceStore.suggestions(ctx).take(3)
        if (top.isEmpty()) {
            TestLog.add(ctx, "추천할 목적지가 없어 팝업을 띄우지 않음")
            return false
        }
        NotificationManagerCompat.from(ctx).createNotificationChannel(
            NotificationChannel(CHANNEL, "목적지 추천", NotificationManager.IMPORTANCE_HIGH)
        )

        val title = "${top[0].place.name} 안내할까요?"
        val text = "${top[0].reason} · 누르면 안내 시작"
        val car = CarAppExtender.Builder()
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open(ctx, 1, top[0].place))
            .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
        top.drop(1).forEachIndexed { i, s -> car.addAction(R.drawable.ic_nav, s.place.name, open(ctx, i + 2, s.place)) }

        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_nav)
            .setContentTitle(title)
            .setContentText(top[0].reason)
            .setContentIntent(
                PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .extend(car.build())

        return try {
            CarNotificationManager.from(ctx).notify(ID, n)
            TestLog.add(ctx, "추천 팝업: ${top.joinToString { "${it.place.name}(${it.reason})" }}")
            true
        } catch (e: SecurityException) {
            TestLog.add(ctx, "알림 권한 없음: ${e.message}")
            false
        }
    }

    fun cancel(ctx: Context) = CarNotificationManager.from(ctx).cancel(ID)

    /** 목적지가 바뀌면 이전 알림의 값이 남지 않도록 갱신한다. */
    private fun open(ctx: Context, code: Int, p: Place): PendingIntent = CarPendingIntent.getCarApp(
        ctx, code,
        Intent(Intent.ACTION_VIEW)
            .setComponent(ComponentName(ctx, NaviCarAppService::class.java))
            .putExtra(EXTRA_PLACE, p.key),
        PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
