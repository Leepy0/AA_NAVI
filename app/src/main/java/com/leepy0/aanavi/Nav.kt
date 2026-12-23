package com.leepy0.aanavi

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import com.leepy0.aanavi.PlaceStore.navFormat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 차 화면 내비(마지막에 쓴 내비)에 안내를 요청하는 주소 형식.
 * 문서상 셋 다 목적지를 바꾸고 안내를 시작하는 요청이지만, TMAP·네이버가 어느 것을 받는지는 실차에서 확인해야 한다.
 * https://developer.android.com/develop/devices/assistant/intents-assistant-nav-app
 */
enum class NavFormat(val label: String) {
    COORD("방식 1: 좌표"),
    COORD_NAME("방식 2: 좌표와 이름"),
    NAVIGATION("방식 3: 안내 시작 명시");

    fun uri(p: Place): Uri {
        val at = "${p.lat},${p.lng}"
        return Uri.parse(
            when (this) {
                COORD -> "geo:$at"
                COORD_NAME -> "geo:$at?q=$at(${Uri.encode(p.name)})"
                NAVIGATION -> "geo:$at?q=${Uri.encode(p.name)}&mode=d&intent=navigation"
            }
        )
    }
}

object CarNav {
    /** 차 화면 내비에 안내를 요청한다. 요청이 거절되면 차 화면에 알리고 기록한다. */
    fun start(car: CarContext, p: Place, from: String, format: NavFormat = car.navFormat): Boolean {
        val uri = format.uri(p)
        return try {
            car.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
            PlaceStore.recordVisit(car, p)
            TestLog.add(car, "[$from] ${p.name} 안내 요청(${format.label}): $uri")
            true
        } catch (e: Exception) {
            TestLog.add(car, "[$from] ${p.name} 안내 요청 실패(${format.label}): ${e.javaClass.simpleName} ${e.message}")
            CarToast.makeText(car, "내비에 안내를 요청하지 못했습니다", CarToast.LENGTH_LONG).show()
            false
        }
    }
}

/** 휴대폰에서 내비 앱을 직접 여는 방법. 목적지는 들어가지만 안내 시작은 내비에서 한 번 눌러야 한다. */
enum class PhoneNav(val label: String) {
    TMAP("TMAP"),
    NAVER("네이버 지도");

    fun launch(ctx: Context, p: Place, from: String) {
        val n = Uri.encode(p.name)
        val uri = when (this) {
            TMAP -> "tmap://route?goalname=$n&goalx=${p.lng}&goaly=${p.lat}"
            NAVER -> "nmap://navigation?dlat=${p.lat}&dlng=${p.lng}&dname=$n&appname=${ctx.packageName}"
        }
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            PlaceStore.recordVisit(ctx, p)
            TestLog.add(ctx, "[$from] $label 호출: $uri")
        } catch (e: Exception) {
            TestLog.add(ctx, "[$from] $label 실패: ${e.javaClass.simpleName} ${e.message}")
        }
    }
}

/** 차에서 본 결과를 나중에 휴대폰 화면에서 확인하려고 파일에 남긴다. */
object TestLog {
    private const val TAG = "AANAVI"

    private fun file(ctx: Context) = File(ctx.filesDir, "log.txt")

    fun add(ctx: Context, msg: String) {
        Log.i(TAG, msg)
        val t = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(Date())
        file(ctx).appendText("$t $msg\n")
    }

    fun read(ctx: Context): String = file(ctx).takeIf { it.exists() }?.readText().orEmpty()

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
