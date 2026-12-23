package com.leepy0.aanavi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.leepy0.aanavi.PlaceStore.nameAskKey
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 앱이 저장한 장소에 주소로 이름을 붙이고, 차에서 내린 뒤 휴대폰 알림으로 이름을 묻는다.
 * 주소를 찾지 못하면 "자주 가는 곳 1" 같은 이름으로 두고 그래도 묻는다. 주소는 다음에 내릴 때나 앱을 열 때 다시 찾는다.
 */
object NameAsk {
    const val EXTRA_RENAME = "rename"
    const val INPUT = "name"
    private const val CHANNEL = "name"
    private const val ID = 2

    @Volatile var driving = false

    /** 주소를 찾은 뒤 묻는다. 달리는 중이면 내릴 때까지 미룬다. */
    fun request(ctx: Context, place: Place) {
        val app = ctx.applicationContext
        app.nameAskKey = place.key
        fillAddress(app, place) { if (!driving) post(app) }
    }

    /** 차에서 내렸다. 미뤄 둔 것이 있으면 묻는다. */
    fun afterDrive(ctx: Context) {
        val app = ctx.applicationContext
        val key = app.nameAskKey ?: return retryAddresses(app) {}
        val place = PlaceStore.find(app, key)
        if (place == null) app.nameAskKey = null else request(app, place)
    }

    /** 아직 주소를 못 찾은 장소들의 주소를 찾는다. 하나라도 바뀌면 [onChange] */
    fun retryAddresses(ctx: Context, onChange: () -> Unit) {
        val app = ctx.applicationContext
        PlaceStore.places(app).filter { it.address == null }.forEach { p ->
            fillAddress(app, p) { if (it) onChange() }
        }
    }

    /** 그 자리의 짧은 주소. 통신을 기다리므로 메인 스레드에서 부르지 말 것. 찾지 못하면 null */
    fun addressAt(ctx: Context, at: LatLng): String? = if (!Geocoder.isPresent()) null else runCatching {
        @Suppress("DEPRECATION")
        Geocoder(ctx, Locale.KOREA).getFromLocation(at.lat, at.lng, 1)?.firstOrNull()?.getAddressLine(0)
    }.getOrNull()?.let(::shortAddress)

    /** 주소를 찾아 저장하고, 아직 "자주 가는 곳 1" 같은 이름이면 주소로 바꾼다. [done]은 메인 스레드에서 불리고, 바뀌었으면 true */
    private fun fillAddress(app: Context, place: Place, done: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (place.address != null || !Geocoder.isPresent()) {
            main.post { done(false) }
            return
        }
        thread {
            val address = addressAt(app, place.at)
            main.post {
                // 찾는 사이 사용자가 이름을 정했으면 이름은 그대로 둔다.
                val now = PlaceStore.find(app, place.key)
                val change = address != null && now != null
                if (change) {
                    val rename = now.unnamed && now.name.startsWith(PlaceCodec.AUTO_NAME)
                    PlaceStore.put(app, now.copy(name = if (rename) address else now.name, address = address))
                }
                TestLog.add(app, if (address == null) "주소를 찾지 못함: ${place.name}" else "주소 찾음: ${place.name}, $address")
                done(change)
            }
        }
    }

    private fun post(app: Context) {
        val place = app.nameAskKey?.let { PlaceStore.find(app, it) } ?: return
        app.nameAskKey = null
        if (!place.unnamed) return
        val nm = NotificationManagerCompat.from(app)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "새 장소 이름 묻기", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            app, 1,
            Intent(app, MainActivity::class.java).putExtra(EXTRA_RENAME, place.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 입력한 글을 시스템이 실어 보내므로 내용을 바꿀 수 있어야 한다.
        val reply = PendingIntent.getBroadcast(
            app, 2,
            Intent(app, NameReceiver::class.java).putExtra(EXTRA_RENAME, place.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("${place.name}, 어떤 곳인가요?")
            .setContentText(if (place.auto) "자주 주차해서 저장한 곳입니다" else "차에서 저장한 곳입니다")
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .addAction(
                NotificationCompat.Action.Builder(R.drawable.ic_pin, "이름 입력", reply)
                    .addRemoteInput(RemoteInput.Builder(INPUT).setLabel("예: 집, 회사").build())
                    .build()
            )
            .build()
        try {
            nm.notify(ID, n)
            TestLog.add(app, "이름을 묻는 알림을 띄움: ${place.name}")
        } catch (e: SecurityException) {
            TestLog.add(app, "알림 권한이 없어 이름을 묻지 못함: ${e.message}")
        }
    }

    /** 입력을 받은 알림은 바꿔 띄워야 '보내는 중' 표시가 끝난다. 저장된 것을 잠깐 보여 주고 사라진다. */
    fun saved(ctx: Context, name: String) {
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_ok)
            .setContentTitle("'$name' 이름으로 저장했습니다")
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setTimeoutAfter(5_000)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(ID, n)
        } catch (e: SecurityException) {
            TestLog.add(ctx, "알림 권한이 없어 저장 확인을 띄우지 못함: ${e.message}")
        }
    }

    fun cancel(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID)
}

/** 알림에서 바로 입력한 이름을 저장한다. */
class NameReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val name = PlaceCodec.clean(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NameAsk.INPUT)?.toString().orEmpty())
        val place = intent.getStringExtra(NameAsk.EXTRA_RENAME)?.let { PlaceStore.find(ctx, it) }
        if (name.isBlank() || place == null) return NameAsk.cancel(ctx)
        PlaceStore.put(ctx, place.copy(name = name, unnamed = false))
        NameAsk.saved(ctx, name)
    }
}

/** "대한민국 서울특별시 중구 세종대로 110"에서 시·군·구까지를 뗀다. 남는 것이 없으면 null */
fun shortAddress(line: String): String? = PlaceCodec.clean(line).split(" ")
    .dropWhile { it == "대한민국" || Regex("[가-힣]+(도|시|군|구)").matches(it) }
    .joinToString(" ")
    .ifBlank { null }
