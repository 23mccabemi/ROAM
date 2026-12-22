package com.michael.roam.update
import android.content.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
object Updates { fun schedule(context: Context) {} }
class UpdateReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) {} }
@Composable fun UpdateSection(auto: Boolean, onAuto: (Boolean) -> Unit) {}
@Composable fun UpdateBanner(modifier: Modifier) {}
