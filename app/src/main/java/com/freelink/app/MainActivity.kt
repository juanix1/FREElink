package com.freelink.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF64E6C2),
                    background = Color(0xFF071411),
                    surface = Color(0xFF10231D)
                )
            ) {
                FreeLinkHome()
            }
        }
    }
}

@Composable
private fun FreeLinkHome() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF071411)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "FREElink",
                        color = Color(0xFF64E6C2),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Connect nearby. Stay connected.",
                        color = Color(0xFFB4C8C0),
                        fontSize = 13.sp
                    )
                }
                Text("● OFFLINE", color = Color(0xFF64E6C2), fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("YOUR NETWORK", color = Color(0xFFB4C8C0), fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "No devices connected",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Nearby discovery is coming in the next development milestone.",
                        color = Color(0xFFB4C8C0),
                        fontSize = 13.sp
                    )
                }
            }

            Button(
                onClick = { },
                modifier = Modifier.fillMaxWidth(),
                enabled = false
            ) {
                Text("Find nearby devices — coming soon")
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF10231D))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("HOW FREElink WILL WORK", color = Color(0xFF64E6C2), fontWeight = FontWeight.Bold)
                    Text("A  →  B  →  C  →  D", color = Color.White, fontSize = 22.sp)
                    Text(
                        "Participating phones can pass encrypted messages to nearby phones, helping them travel beyond a single direct connection.",
                        color = Color(0xFFB4C8C0),
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))
            Text(
                "EARLY PROTOTYPE  •  VERSION 0.1.0",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Color(0xFF6F8980),
                fontSize = 10.sp
            )
        }
    }
}
