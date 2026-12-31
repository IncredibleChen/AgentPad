package com.example.agentpad

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.agentpad.data.WebViewBaiduSearch
import com.example.agentpad.ui.AppRoot

class MainActivity : ComponentActivity() {
    /** 从定时任务通知进入时携带的提示词；在 Compose 内消费后置空。 */
    private var taskPrompt by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebViewBaiduSearch.attach(this)
        // 应用默认深色：状态栏 / 导航栏强制用浅色（白色）图标与文字；切到浅色主题时由 AgentPadTheme 动态改回深色图标
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        taskPrompt = intent?.getStringExtra(EXTRA_TASK_PROMPT)
        setContent {
            val vm: AppViewModel = viewModel()
            val prompt = taskPrompt
            LaunchedEffect(prompt) {
                if (prompt != null) {
                    vm.consumeTaskPrompt(prompt)
                    taskPrompt = null
                }
            }
            AppRoot(vm)
        }
    }

    override fun onStart() {
        super.onStart()
        // 进入软件（冷启动 / 从后台回到前台）后自动释放后台内存：回收其它应用后台进程 + 清理本应用非活跃缓存 + 换出历史会话正文
        ViewModelProvider(this)[AppViewModel::class.java].onAppForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_TASK_PROMPT)?.let { taskPrompt = it }
    }

    override fun onDestroy() {
        WebViewBaiduSearch.detach(this)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TASK_PROMPT = "task_prompt"
    }
}
