package com.example.telepatologia.tv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.example.telepatologia.tv.ui.TvApp
import com.example.telepatologia.tv.ui.theme.TvappTheme

class MainActivity : ComponentActivity() {
    private val vm: TvViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // la TV no debe dormirse durante la sesion
        setContent {
            TvappTheme(isInDarkTheme = true) { TvApp(vm) }
        }
    }
}
