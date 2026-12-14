package com.wxgate.app

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/**
 * 中转页：要一次录屏授权，然后把「读码配对」服务拉起来，再跳到开发者选项。
 * 用户在那边的配对窗口里待着不动，剩下的我们自己做。
 */
class PairScanActivity : AppCompatActivity() {

    private val askProjection =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode != RESULT_OK || res.data == null) {
                Toast.makeText(this, "没给录屏权限，就看不见配对码", Toast.LENGTH_LONG).show()
                finish()
                return@registerForActivityResult
            }
            val i = Intent(this, PairScanService::class.java)
                .putExtra(PairScanService.EXTRA_CODE, res.resultCode)
                .putExtra(PairScanService.EXTRA_DATA, res.data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            }
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MediaProjectionManager::class.java)
        askProjection.launch(mgr.createScreenCaptureIntent())
    }
}