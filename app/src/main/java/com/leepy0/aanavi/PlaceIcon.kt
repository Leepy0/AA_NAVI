package com.leepy0.aanavi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat

/** 장소를 글보다 먼저 알아보게 하는 아이콘. 고르지 않았으면 이름에 든 낱말로 짐작한다. */
enum class PlaceIcon(val label: String, @DrawableRes val res: Int, private vararg val words: String) {
    FAMILY("가족", R.drawable.ic_family, "부모", "엄마", "아빠", "어머니", "아버지", "할머니", "할아버지", "본가", "처가", "처갓", "시댁", "친정"),
    SCHOOL("학교", R.drawable.ic_school, "학교", "학원", "유치원", "어린이집", "대학", "도서관"),
    FOOD("음식점", R.drawable.ic_food, "식당", "맛집", "음식", "밥집", "고깃집"),
    HOSPITAL("병원", R.drawable.ic_hospital, "병원", "의원", "치과", "약국", "한의원"),
    CAFE("카페", R.drawable.ic_cafe, "카페", "커피", "스타벅스"),
    SHOP("마트", R.drawable.ic_shop, "마트", "시장", "백화점", "쇼핑", "아울렛", "코스트코", "홈플러스"),
    GYM("운동", R.drawable.ic_gym, "헬스", "체육", "운동", "수영", "골프", "필라테스", "요가"),
    WORK("회사", R.drawable.ic_work, "회사", "사무실", "직장", "공장", "본사", "출근"),
    HOME("집", R.drawable.ic_home, "집", "home"),
    PARKING("주차", R.drawable.ic_parking, "주차"),
    PIN("장소", R.drawable.ic_pin);

    companion object {
        private const val TILE_PX = 192
        private const val TILE = 0xFF2A3040.toInt()
        private const val TILE_FIRST = 0xFF5B78FF.toInt()

        fun of(p: Place): PlaceIcon = p.icon
            ?: (if (p.unnamed) PARKING.takeIf { p.auto } else entries.find { i -> i.words.any { p.name.contains(it, ignoreCase = true) } })
            ?: if (p.auto) PARKING else PIN

        /** 차 화면에 넣을 둥근 아이콘. 1순위만 강조색이다. */
        fun tile(ctx: Context, p: Place, highlight: Boolean): Bitmap = tile(ctx, of(p).res, highlight)

        fun tile(ctx: Context, @DrawableRes res: Int, highlight: Boolean): Bitmap {
            val bitmap = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val half = TILE_PX / 2f
            canvas.drawCircle(half, half, half, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (highlight) TILE_FIRST else TILE })
            val inset = (TILE_PX * 0.23f).toInt()
            ContextCompat.getDrawable(ctx, res)!!.mutate().apply {
                setTint(Color.WHITE)
                setBounds(inset, inset, TILE_PX - inset, TILE_PX - inset)
                draw(canvas)
            }
            return bitmap
        }
    }
}

val Place.shownIcon: PlaceIcon get() = PlaceIcon.of(this)
