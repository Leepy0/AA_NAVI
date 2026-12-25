package com.leepy0.aanavi

import android.app.Activity
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.leepy0.aanavi.ui.UpdateNotice

/**
 * Play 배포판의 업데이트. Google Play 인앱 업데이트(FLEXIBLE)로 앱을 쓰는 동안 받고, 사용자가 누를 때만 다시 시작해 적용한다.
 * 다시 시작하면 차 화면 연결도 끊기므로 스스로 적용하지 않는다. GitHub 배포판은 src/github의 같은 이름 파일을 쓴다.
 */
class UpdateUi(
    private val activity: ComponentActivity,
    private val onNotice: (UpdateNotice?) -> Unit,
    createManager: () -> AppUpdateManager = { AppUpdateManagerFactory.create(activity) },
) : DefaultLifecycleObserver {
    // 액티비티가 준비되기 전에 만들어지므로 처음 쓸 때 만든다.
    private val manager by lazy(createManager)

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        // 취소는 사용자가 고른 것이라 알리지 않는다. 카드는 그대로 남아 다시 누를 수 있다.
        if (it.resultCode != Activity.RESULT_OK && it.resultCode != Activity.RESULT_CANCELED) toast("업데이트를 시작하지 못했습니다. 잠시 뒤 다시 시도하세요")
    }

    private val listener = InstallStateUpdatedListener { s ->
        when (s.installStatus()) {
            InstallStatus.DOWNLOADING -> onNotice(downloading(s.bytesDownloaded(), s.totalBytesToDownload()))
            InstallStatus.FAILED -> {
                TestLog.add(activity, "업데이트 실패: 코드 ${s.installErrorCode()}")
                toast("업데이트하지 못했습니다. 잠시 뒤 다시 시도하세요")
                autoCheck()
            }
            else -> autoCheck()
        }
    }

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) = manager.registerListener(listener)

    override fun onDestroy(owner: LifecycleOwner) = manager.unregisterListener(listener)

    /** 화면에 돌아올 때마다 조용히 확인한다. 받아 두고 적용하지 않은 업데이트도 이때 다시 알린다. */
    fun autoCheck() {
        manager.appUpdateInfo
            .addOnSuccessListener { if (!activity.isDestroyed) onNotice(noticeOf(it)) }
            .addOnFailureListener { TestLog.add(activity, "업데이트 확인 실패: ${it.message}") }
    }

    /** 지금 상태에서 할 다음 일을 한다: 받기 시작하거나, 받아 둔 것을 적용하거나, 결과를 알린다. */
    fun check() {
        // AppUpdateInfo는 한 번만 쓸 수 있어 누를 때마다 새로 받는다.
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                if (activity.isDestroyed) return@addOnSuccessListener
                onNotice(noticeOf(info))
                when {
                    info.installStatus() == InstallStatus.DOWNLOADED ->
                        manager.completeUpdate().addOnFailureListener { failed("업데이트를 적용하지 못했습니다", it) }
                    info.busy -> toast("업데이트를 받는 중입니다")
                    info.offered -> start(info)
                    else -> toast("최신 버전입니다")
                }
            }
            // Play에서 설치하지 않은 앱도 여기로 온다.
            .addOnFailureListener { failed("업데이트를 확인하지 못했습니다. Google Play에서 설치한 앱인지 확인하세요", it) }
    }

    private fun start(info: AppUpdateInfo) {
        val type = if (info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) AppUpdateType.FLEXIBLE else AppUpdateType.IMMEDIATE
        val started = runCatching { manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(type).build()) }
        if (started.getOrDefault(false) != true) failed("업데이트를 시작하지 못했습니다. Google Play에서 업데이트하세요", started.exceptionOrNull())
    }

    private fun failed(msg: String, why: Throwable?) {
        TestLog.add(activity, "$msg: ${why?.message}")
        toast(msg)
    }

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()

    private val AppUpdateInfo.offered
        get() = updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE ||
            updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS

    private val AppUpdateInfo.busy
        get() = installStatus() in setOf(InstallStatus.PENDING, InstallStatus.DOWNLOADING, InstallStatus.INSTALLING)

    private fun noticeOf(info: AppUpdateInfo): UpdateNotice? = when {
        info.installStatus() == InstallStatus.DOWNLOADED ->
            UpdateNotice("업데이트를 받았습니다", "앱을 다시 시작하면 새 버전이 적용됩니다. 차에 연결 중이면 내린 뒤에 하세요.", "다시 시작해 적용")
        info.busy -> downloading(info.bytesDownloaded(), info.totalBytesToDownload())
        info.offered ->
            UpdateNotice("새 버전이 나왔습니다 (${versionName(info.availableVersionCode())})", "받는 동안에도 앱을 계속 쓸 수 있습니다.", "업데이트")
        else -> null
    }

    private fun downloading(done: Long, total: Long) =
        UpdateNotice("업데이트를 받는 중입니다", "다 받으면 여기에서 적용할 수 있습니다.", progress = if (total > 0) done.toFloat() / total else 0f)

    companion object {
        /** 402 → "0.4.2". app/build.gradle.kts의 versionCode 규칙을 거꾸로 푼다. */
        fun versionName(code: Int) = "${code / 10000}.${code / 100 % 100}.${code % 100}"
    }
}
