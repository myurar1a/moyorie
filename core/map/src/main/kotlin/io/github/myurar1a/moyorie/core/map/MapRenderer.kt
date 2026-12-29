package io.github.myurar1a.moyorie.core.map

import androidx.compose.runtime.Composable
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.myurar1a.moyorie.core.model.MapEngine
import javax.inject.Inject
import javax.inject.Singleton

interface MapRenderer {
    val engine: MapEngine

    @Composable
    fun RenderPlaceholder()
}

@Singleton
class MapLibreMapRenderer @Inject constructor() : MapRenderer {
    override val engine: MapEngine = MapEngine.MAPLIBRE

    @Composable
    override fun RenderPlaceholder() = Unit
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CoreMapModule {
    @Binds
    @IntoSet
    abstract fun bindMapLibreRenderer(impl: MapLibreMapRenderer): MapRenderer
}
