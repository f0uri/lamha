package com.lamha.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.lamha.app.ui.FeedScreen
import com.lamha.app.ui.Ink
import com.lamha.app.ui.LamhaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LamhaTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
                    FeedScreen()
                }
            }
        }
    }
}
