package io.github.myurar1a.moyorie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dagger.hilt.android.AndroidEntryPoint
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.privilege.PrivilegeExecutor
import io.github.myurar1a.moyorie.core.updater.AppUpdater
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var locationSource: LocationSource

    @Inject
    lateinit var mapRenderers: Set<@JvmSuppressWildcards MapRenderer>

    @Inject
    lateinit var privilegeExecutor: PrivilegeExecutor

    @Inject
    lateinit var appUpdater: AppUpdater

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engines = mapRenderers.map { it.engine.name }.sorted().joinToString(", ")
        setContent {
            MoyorieTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "モヨリー (Phase 1 Skeleton)",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(text = "applicationId: ${BuildConfig.APPLICATION_ID}")
                        Text(text = "location: ${locationSource.id}")
                        Text(text = "maps: $engines")
                        Text(text = "privilege: ${privilegeExecutor.backendName}")
                        Text(text = "updater: ${appUpdater.channelName}")
                    }
                }
            }
        }
    }
}

@Composable
private fun MoyorieTheme(content: @Composable () -> Unit) {
    val darkTheme = isSystemInDarkTheme()
    val context = LocalContext.current
    val colorScheme = if (darkTheme) {
        dynamicDarkColorScheme(context)
    } else {
        dynamicLightColorScheme(context)
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
