package com.example.agentpad

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.agentpad.ui.AppRoot

class MainActivity : ComponentActivity() {
    /** 从定时任务通知进入时携带的提示词；在 Compose 内消费后置空。 */
    private var taskPrompt by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_TASK_PROMPT)?.let { taskPrompt = it }
    }

    companion object {
        const val EXTRA_TASK_PROMPT = "task_prompt"
    }
}
