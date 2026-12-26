package com.gasan.gosakino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.gasan.gosakino.ui.AppRoot
import com.gasan.gosakino.ui.GosaKinoTheme
import com.gasan.gosakino.ui.Pink

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GosaKinoTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().background(Pink.Bg),
                    color = Pink.Bg,
                ) {
                    AppRoot()
                }
            }
        }
    }
}
