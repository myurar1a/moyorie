package io.github.myurar1a.moyorie.impl.map.play

import androidx.compose.runtime.Composable
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.MapEngine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoogleMapRenderer @Inject constructor() : MapRenderer {
    override val engine: MapEngine = MapEngine.GOOGLE_MAPS

    @Composable
    override fun RenderPlaceholder() = Unit
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayMapModule {
    @Binds
    @IntoSet
    abstract fun bindGoogleMapRenderer(impl: GoogleMapRenderer): MapRenderer
}
