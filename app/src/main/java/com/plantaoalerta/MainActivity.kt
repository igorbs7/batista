package com.plantaoalerta

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.plantaoalerta.ui.navigation.MainScreen
import com.plantaoalerta.ui.theme.PlantaoAlertaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PlantaoAlertaTheme {
                MainScreen()
            }
        }
    }
}
