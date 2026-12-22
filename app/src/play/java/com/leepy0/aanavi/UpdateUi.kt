package com.leepy0.aanavi

import android.app.Activity

/** Play 배포판은 Google Play가 업데이트하므로 자체 업데이트가 없다. GitHub 배포판은 src/github의 같은 이름 파일을 쓴다. */
class UpdateUi(@Suppress("UNUSED_PARAMETER") activity: Activity) {
    val available = false

    fun autoCheck() = Unit

    fun check() = Unit
}
