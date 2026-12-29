package io.github.myurar1a.moyorie.core.common

/**
 * Minimal result wrapper placeholder for Phase 1 scaffolding.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val cause: Throwable, val message: String? = null) : AppResult<Nothing>
}
