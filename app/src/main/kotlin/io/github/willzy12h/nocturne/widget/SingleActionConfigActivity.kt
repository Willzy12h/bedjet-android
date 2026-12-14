package io.github.willzy12h.nocturne.widget

import android.os.Bundle
import androidx.activity.ComponentActivity

class SingleActionConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWidget(single = true)
    }
}
