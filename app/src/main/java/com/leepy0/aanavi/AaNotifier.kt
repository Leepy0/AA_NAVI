package com.leepy0.aanavi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarNotificationManager
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.HandlerCompat
import com.leepy0.aanavi.PlaceStore.popupDirect
import com.leepy0.aanavi.PlaceStore.popupKeep
import com.leepy0.aanavi.car.NaviCarAppService

/** 차 화면 팝업을 얼마 동안 다시 띄울지. Android Auto는 팝업을 잠깐만 보여 주고, 그 시간은 앱이 정할 수 없다. */
enum class PopupKeep(val label: String, val ms: Long) {
    ONCE("한 번만", 0),
    HALF_MINUTE("30초 동안", 30_000),
    MINUTE("1분 동안", 60_000),
}

/**
 * 차 화면 추천 팝업. 본문은 1순위, 버튼 두 개는 2·3순위 목적지다. (차 화면 알림의 버튼은 두 개까지다.)
 * 누르면 [PopupReceiver]가 받아 바로 내비에 안내를 요청한다.
 *
 * 팝업이 사라져도 고를 수 있게, 누르거나 닫기 전까지 [PopupKeep] 동안 같은 알림을 다시 올린다.
 * 같은 알림을 갱신하면 팝업이 다시 뜬다(한 번만 알리기를 켠 알림만 예외).
 * https://developer.android.com/reference/androidx/car/app/notification/CarAppExtender
 */
object AaNotifier {
    const val EXTRA_PLACE = "place"
    const val EXTRA_RANK = "rank"
    const val ACTION_CLOSED = "com.leepy0.aanavi.POPUP_CLOSED"
    private const val CHANNEL = "suggest"

    /** 다시 띄울 때 쓴다. 휴대폰이 그때마다 소리를 내지 않게 소리와 진동만 뺐다. */
    private const val QUIET_CHANNEL = "suggest_again"
    private const val ID = 1

    /** 팝업 하나가 떠 있는 시간(문서에 없어 짐작한 값)보다 조금 짧게 잡아, 사라지기 전에 다시 올린다. */
    private const val AGAIN_MS = 7_000L
    private val main = Handler(Looper.getMainLooper())
    private val again = Any()

    /** 팝업을 띄웠으면 true */
    fun post(ctx: Context, here: LatLng? = Loc.last(ctx)): Boolean {
        stopAgain()
        val top = PlaceStore.suggestions(ctx, here).take(3)
        if (top.isEmpty()) {
            TestLog.add(ctx, "추천할 목적지가 없어 팝업을 띄우지 않음")
            return false
        }
        val channels = NotificationManagerCompat.from(ctx)
        channels.createNotificationChannel(NotificationChannel(CHANNEL, "목적지 추천", NotificationManager.IMPORTANCE_HIGH))
        channels.createNotificationChannel(
            NotificationChannel(QUIET_CHANNEL, "목적지 추천 다시 띄우기", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )

        return try {
            CarNotificationManager.from(ctx).notify(ID, build(ctx, top, CHANNEL))
            val now = System.currentTimeMillis()
            Timeline.popupAt = now
            PlaceStore.record(ctx, Shown(now, top.map { it.place.key }))
            TestLog.add(
                ctx,
                "추천 팝업${Timeline.since(ctx, Timeline.AUTO_TO_POPUP, Timeline.autoAt, now)}: " +
                    top.joinToString { "${it.place.name}(${it.reason}, ${(it.share * 100).toInt()}%)" },
            )
            showAgain(ctx.applicationContext, top, until = now + ctx.popupKeep.ms, count = 1)
            true
        } catch (e: SecurityException) {
            TestLog.add(ctx, "알림 권한 없음: ${e.message}")
            false
        }
    }

    /** 팝업을 지우고 다시 띄우기도 멈춘다. 목적지를 골랐거나, 차에서 닫았거나, 연결이 끊겼을 때. */
    fun cancel(ctx: Context) {
        stopAgain()
        CarNotificationManager.from(ctx).cancel(ID)
    }

    private fun stopAgain() = main.removeCallbacksAndMessages(again)

    /** [until]까지 [AGAIN_MS]마다 같은 추천을 다시 올린다. 띄운 기록(적중률)에는 처음 한 번만 남는다. */
    private fun showAgain(app: Context, top: List<Suggestion>, until: Long, count: Int) {
        if (System.currentTimeMillis() + AGAIN_MS > until) return
        HandlerCompat.postDelayed(main, {
            try {
                CarNotificationManager.from(app).notify(ID, build(app, top, QUIET_CHANNEL))
                TestLog.add(app, "추천 팝업 다시 띄움 (${count}번째)")
                showAgain(app, top, until, count + 1)
            } catch (e: SecurityException) {
                TestLog.add(app, "알림 권한 없음: ${e.message}")
            }
        }, again, AGAIN_MS)
    }

    private fun build(ctx: Context, top: List<Suggestion>, channel: String): NotificationCompat.Builder {
        val direct = ctx.popupDirect
        val title = "${top[0].place.name} 안내할까요?"
        val text = "${top[0].reason} · 누르면 안내 시작"
        // 차에서 닫거나 휴대폰에서 밀어 지우면 다시 띄우지 않는다.
        val closed = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, PopupReceiver::class.java).setAction(ACTION_CLOSED), PendingIntent.FLAG_IMMUTABLE,
        )
        val car = CarAppExtender.Builder()
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(PlaceIcon.tile(ctx, top[0].place, highlight = true))
            .setContentIntent(tap(ctx, 1, top[0].place, direct))
            .setDeleteIntent(closed)
            .setImportance(NotificationManagerCompat.IMPORTANCE_HIGH)
        top.drop(1).forEachIndexed { i, s -> car.addAction(s.place.shownIcon.res, s.place.name, tap(ctx, i + 2, s.place, direct)) }

        return NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_go)
            .setContentTitle(title)
            .setContentText(top[0].reason)
            .setContentIntent(
                PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .setDeleteIntent(closed)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .extend(car.build())
    }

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

/** 차 화면 팝업을 누르거나 닫으면 Android Auto가 이 방송을 보낸다. */
class PopupReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == AaNotifier.ACTION_CLOSED) {
            TestLog.add(ctx, "[팝업] 닫음. 다시 띄우지 않음")
            return AaNotifier.cancel(ctx)
        }
        val key = intent.getStringExtra(AaNotifier.EXTRA_PLACE) ?: return
        val place = PlaceStore.find(ctx, key) ?: return TestLog.add(ctx, "[팝업] 삭제된 목적지: $key")
        Nav.fromPopup(ctx, intent, place, intent.getIntExtra(AaNotifier.EXTRA_RANK, 0))
    }
}
