package com.leepy0.aanavi

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import com.leepy0.aanavi.PlaceStore.navFormat
import com.leepy0.aanavi.PlaceStore.popupDirect
import com.leepy0.aanavi.car.NaviCarAppService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 내비에 안내를 요청하는 방식.
 * 방식 1~3은 차 화면 내비(마지막에 쓴 내비)에 보내는 주소 형식이다. 문서상 셋 다 목적지를 바꾸고 안내를 시작하는 요청이지만,
 * 네이버 지도가 어느 것에서 바로 안내를 시작하는지는 실차에서 확인해야 한다.
 * https://developer.android.com/develop/devices/assistant/intents-assistant-nav-app
 * 방식 4는 휴대폰의 네이버 지도를 직접 연다. 휴대폰에서 시작한 안내는 차 화면에도 뜨지만, 경로 미리보기에서 멈출 수 있다.
 */
enum class NavFormat(val label: String, val viaPhone: Boolean = false) {
    COORD("방식 1: 좌표"),
    COORD_NAME("방식 2: 좌표와 이름"),
    NAVIGATION("방식 3: 안내 시작 명시"),
    PHONE("방식 4: 휴대폰 네이버 지도 호출", viaPhone = true);

    /** 차 화면 내비에 보낼 주소. 방식 4가 막혔을 때는 방식 1로 보낸다. */
    fun uri(p: Place): Uri {
        val at = "${p.lat},${p.lng}"
        return Uri.parse(
            when (this) {
                COORD, PHONE -> "geo:$at"
                COORD_NAME -> "geo:$at?q=$at(${Uri.encode(p.name)})"
                // q에 이름을 넣으면 내비가 "집" 같은 이름으로 검색하므로 좌표를 넣는다.
                NAVIGATION -> "geo:0,0?q=$at&mode=d&intent=navigation"
            }
        )
    }
}

object Nav {
    /** 이 앱의 차 화면에서 안내를 요청한다. 요청이 거절되면 차 화면에 알리고 기록한다. */
    fun fromCar(car: CarContext, p: Place, from: String, format: NavFormat = car.navFormat, rank: Int = 0): Boolean {
        PlaceStore.record(car, Pick(System.currentTimeMillis(), p.key, rank))
        if (format.viaPhone) {
            if (PhoneNaver.launch(car, p, from, foreground = false)) return true
            CarToast.makeText(car, "휴대폰에서 '다른 앱 위에 표시'를 허용해야 합니다", CarToast.LENGTH_LONG).show()
            return false
        }
        val uri = format.uri(p)
        return try {
            car.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
            TestLog.add(car, "[$from] ${p.name} 안내 요청(${format.label}): $uri")
            true
        } catch (e: Exception) {
            TestLog.add(car, "[$from] ${p.name} 안내 요청 실패(${format.label}): ${e.javaClass.simpleName} ${e.message}")
            CarToast.makeText(car, "내비에 안내를 요청하지 못했습니다", CarToast.LENGTH_LONG).show()
            false
        }
    }

    /**
     * 차 화면 팝업을 눌렀을 때. 이 앱의 차 화면을 거치지 않고, Android Auto가 방송에 실어 준 연결로 바로 요청한다.
     * @param tapped Android Auto가 보낸 방송. 다른 인텐트로는 요청할 수 없다.
     */
    fun fromPopup(ctx: Context, tapped: Intent, p: Place, rank: Int) {
        val from = "팝업 ${rank}순위"
        val tapAt = System.currentTimeMillis()
        PlaceStore.record(ctx, Pick(tapAt, p.key, rank))
        TestLog.add(ctx, "[$from] ${p.name} 누름${Timeline.since(ctx, Timeline.POPUP_TO_TAP, Timeline.popupAt, tapAt)}")
        val format = ctx.navFormat
        if (format.viaPhone && PhoneNaver.launch(ctx, p, from, foreground = false)) return AaNotifier.cancel(ctx)

        val uri = format.uri(p)
        try {
            @Suppress("DEPRECATION") // CarPendingIntent로는 누른 것을 기록할 수 없어 같은 일을 직접 한다.
            CarContext.startCarApp(tapped, Intent(CarContext.ACTION_NAVIGATE, uri))
            val done = System.currentTimeMillis()
            TestLog.add(ctx, "[$from] ${p.name} 안내 요청(${format.label})${Timeline.since(ctx, Timeline.TAP_TO_REQUEST, tapAt, done)}: $uri")
            AaNotifier.cancel(ctx)
        } catch (e: Exception) {
            TestLog.add(ctx, "[$from] 바로 요청 실패: ${e.javaClass.simpleName} ${e.message}")
            viaOwnScreen(ctx, tapped, p, rank)
        }
    }

    /** 바로 요청이 막히면 0.1.4처럼 이 앱의 차 화면을 열어 거기서 요청한다. 그것도 안 되면 다음 팝업부터 그 방식으로 띄운다. */
    private fun viaOwnScreen(ctx: Context, tapped: Intent, p: Place, rank: Int) {
        try {
            @Suppress("DEPRECATION")
            CarContext.startCarApp(tapped, NaviCarAppService.open(ctx, p, rank))
            TestLog.add(ctx, "[팝업 ${rank}순위] 앱의 차 화면을 거쳐 요청")
            AaNotifier.cancel(ctx)
        } catch (e: Exception) {
            TestLog.add(ctx, "[팝업 ${rank}순위] 차 화면 열기도 실패: ${e.javaClass.simpleName} ${e.message}. 팝업을 예전 방식으로 다시 띄움")
            ctx.popupDirect = false
            AaNotifier.post(ctx)
        }
    }
}

/** 휴대폰의 네이버 지도를 직접 연다. 목적지는 들어가지만 안내 시작은 네이버 지도에서 한 번 눌러야 할 수 있다. */
object PhoneNaver {
    /** @param foreground 이 앱이 휴대폰 화면에 떠 있는가. 아니면 '다른 앱 위에 표시' 권한이 있어야 열린다. */
    fun launch(ctx: Context, p: Place, from: String, foreground: Boolean): Boolean {
        if (!foreground && !Settings.canDrawOverlays(ctx)) {
            TestLog.add(ctx, "[$from] '다른 앱 위에 표시' 권한이 없어 휴대폰 네이버 지도를 열지 못함")
            return false
        }
        val uri = "nmap://navigation?dlat=${p.lat}&dlng=${p.lng}&dname=${Uri.encode(p.name)}&appname=${ctx.packageName}"
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            TestLog.add(ctx, "[$from] 휴대폰 네이버 지도 호출: $uri")
            true
        } catch (e: Exception) {
            TestLog.add(ctx, "[$from] 휴대폰 네이버 지도 호출 실패: ${e.javaClass.simpleName} ${e.message}")
            false
        }
    }
}

/** 연결부터 안내 요청까지 구간별로 걸린 시간. 마지막으로 잰 값을 휴대폰 화면에 보여 준다. */
object Timeline {
    const val BLUETOOTH_TO_AUTO = "블루투스 연결 → Android Auto 연결"
    const val AUTO_TO_POPUP = "Android Auto 연결 → 팝업 요청"
    const val POPUP_TO_TAP = "팝업 요청 → 누름"
    const val TAP_TO_REQUEST = "누름 → 안내 요청"
    private val STEPS = listOf(BLUETOOTH_TO_AUTO, AUTO_TO_POPUP, POPUP_TO_TAP, TAP_TO_REQUEST)

    /** 같은 주행의 앞 단계로 볼 수 있는 가장 긴 간격 */
    private const val MAX_MS = 10 * 60_000L

    @Volatile var bluetoothAt = 0L
    @Volatile var autoAt = 0L
    @Volatile var popupAt = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE)

    /** [from]을 잰 적이 있으면 걸린 시간을 저장하고 기록에 붙일 글을 돌려준다. */
    fun since(ctx: Context, step: String, from: Long, to: Long): String {
        val ms = to - from
        if (from == 0L || ms !in 0..MAX_MS) return ""
        prefs(ctx).edit().putLong(step, ms).apply()
        return " (+${ms}ms)"
    }

    fun summary(ctx: Context): String = STEPS.joinToString("\n") { step ->
        val ms = prefs(ctx).getLong(step, -1)
        "$step: ${if (ms < 0) "아직 잰 적 없음" else String.format(Locale.KOREA, "%,dms", ms)}"
    }
}

/** 차에서 본 결과를 나중에 휴대폰 화면에서 확인하려고 파일에 남긴다. */
object TestLog {
    private const val TAG = "AANAVI"
    private const val MAX_BYTES = 200_000L

    private fun file(ctx: Context) = File(ctx.filesDir, "log.txt")

    @Synchronized
    fun add(ctx: Context, msg: String) {
        Log.i(TAG, msg)
        val f = file(ctx)
        // 오래된 앞쪽 절반을 버린다.
        if (f.length() > MAX_BYTES) f.writeText(f.readText().let { it.substring(it.indexOf('\n', it.length / 2) + 1) })
        val t = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.KOREA).format(Date())
        f.appendText("$t $msg\n")
    }

    fun read(ctx: Context): String = file(ctx).takeIf { it.exists() }?.readText().orEmpty()

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
