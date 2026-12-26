package com.gasan.gosakino

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.gasan.gosakino.ui.GosaKinoTvTheme
import com.gasan.gosakino.ui.TvApp

/** GosaKino TV: одна Activity, весь интерфейс — Compose for TV под пульт. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GosaKinoTvTheme {
                TvApp()
            }
        }
    }
}
