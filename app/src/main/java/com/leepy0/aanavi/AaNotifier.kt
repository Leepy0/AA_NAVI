package com.leepy0.aanavi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.leepy0.aanavi.PlaceStore.popupDirect
import com.leepy0.aanavi.car.NaviCarAppService

/**
 * 차 화면 추천 팝업. 본문은 1순위, 버튼 두 개는 2·3순위 목적지다. (차 화면 알림의 버튼은 두 개까지다.)
 * 누르면 [PopupReceiver]가 받아 바로 내비에 안내를 요청한다.
 */
object AaNotifier {
    const val EXTRA_PLACE = "place"
    const val EXTRA_RANK = "rank"
    private const val CHANNEL = "suggest"
    private const val ID = 1

    /** 팝업을 띄웠으면 true */
    fun post(ctx: Context, here: LatLng? = Loc.last(ctx)): Boolean {
        val top = PlaceStore.suggestions(ctx, here).take(3)
        if (top.isEmpty()) {
            TestLog.add(ctx, "추천할 목적지가 없어 팝업을 띄우지 않음")
            return false
        }
        NotificationManagerCompat.from(ctx).createNotificationChannel(
            NotificationChannel(CHANNEL, "목적지 추천", NotificationManager.IMPORTANCE_HIGH)
        )

        val direct = ctx.popupDirect
        val title = "${top[0].place.name} 안내할까요?"
        val text = "${top[0].reason} · 누르면 안내 시작"
        val car = CarAppExtender.Builder()
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(PlaceIcon.tile(ctx, top[0].place, highlight = true))
            .setContentIntent(tap(ctx, 1, top[0].place, direct))
            .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
        top.drop(1).forEachIndexed { i, s -> car.addAction(s.place.shownIcon.res, s.place.name, tap(ctx, i + 2, s.place, direct)) }

        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_go)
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
            val now = System.currentTimeMillis()
            Timeline.popupAt = now
            PlaceStore.record(ctx, Shown(now, top.map { it.place.key }))
            TestLog.add(
                ctx,
                "추천 팝업${Timeline.since(ctx, Timeline.AUTO_TO_POPUP, Timeline.autoAt, now)}: " +
                    top.joinToString { "${it.place.name}(${it.reason}, ${(it.share * 100).toInt()}%)" },
            )
            true
        } catch (e: SecurityException) {
            TestLog.add(ctx, "알림 권한 없음: ${e.message}")
            false
        }
    }

    fun cancel(ctx: Context) = CarNotificationManager.from(ctx).cancel(ID)

    /** 목적지가 바뀌면 이전 알림의 값이 남지 않도록 갱신한다. */
    private fun tap(ctx: Context, rank: Int, p: Place, direct: Boolean): PendingIntent =
        if (direct) {
            // Android Auto가 누를 때 차와의 연결을 실어 보내므로 내용을 바꿀 수 있는 PendingIntent여야 한다.
            PendingIntent.getBroadcast(
                ctx, rank,
                Intent(ctx, PopupReceiver::class.java).putExtra(EXTRA_PLACE, p.key).putExtra(EXTRA_RANK, rank),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
        } else {
            CarPendingIntent.getCarApp(ctx, rank, NaviCarAppService.open(ctx, p, rank), PendingIntent.FLAG_UPDATE_CURRENT)
        }
}

/** 차 화면 팝업을 누르면 Android Auto가 이 방송을 보낸다. */
class PopupReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val key = intent.getStringExtra(AaNotifier.EXTRA_PLACE) ?: return
        val place = PlaceStore.find(ctx, key) ?: return TestLog.add(ctx, "[팝업] 삭제된 목적지: $key")
        Nav.fromPopup(ctx, intent, place, intent.getIntExtra(AaNotifier.EXTRA_RANK, 0))
    }
}
