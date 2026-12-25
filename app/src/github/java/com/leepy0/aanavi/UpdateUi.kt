package com.leepy0.aanavi

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import com.leepy0.aanavi.ui.UpdateNotice
import kotlin.concurrent.thread

/** GitHub 배포판의 업데이트 화면. 대화상자로 묻고 첫 화면 카드([UpdateNotice])는 쓰지 않는다. Play 배포판은 src/play의 같은 이름 파일을 쓴다. */
class UpdateUi(private val activity: Activity, @Suppress("UNUSED_PARAMETER") onNotice: (UpdateNotice?) -> Unit) {
    /** 앱을 연 뒤 한 번만 확인한다. */
    fun autoCheck() {
        if (Updater.autoChecked) return
        Updater.autoChecked = true
        check(manual = false)
    }

    fun check() = check(manual = true)

    /** 자동 확인은 새 버전이 있을 때만 알린다. 수동 확인은 결과를 모두 알린다. */
    private fun check(manual: Boolean) {
        if (manual) toast("업데이트 확인 중…")
        thread {
            val result = runCatching { Updater.check(Updater.currentCode(activity)) }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                result.onSuccess { info ->
                    when {
                        info != null -> AlertDialog.Builder(activity)
                            .setTitle("새 버전 ${info.version}")
                            .setMessage(info.notes.ifBlank { "변경 내용 없음" })
                            .setPositiveButton("설치") { _, _ -> installUpdate(info) }
                            .setNegativeButton("나중에", null)
                            .show()
                        manual -> toast("최신 버전입니다")
                    }
                }.onFailure { if (manual) toast("업데이트 확인 실패: ${it.message}") }
            }
        }
    }

    private fun installUpdate(info: Updater.Info) {
        if (!Updater.canInstall(activity)) {
            toast("이 앱의 '알 수 없는 앱 설치'를 허용한 뒤 다시 확인하세요")
            activity.startActivity(Updater.installPermissionIntent(activity))
            return
        }
        toast("${info.version} 받는 중…")
        thread {
            val apk = runCatching { Updater.download(activity, info) }
            activity.runOnUiThread {
                apk.onSuccess { Updater.install(activity, it) }
                    .onFailure { toast("업데이트 받기 실패: ${it.message}") }
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
}
