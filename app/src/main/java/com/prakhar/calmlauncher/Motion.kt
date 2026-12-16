package com.prakhar.calmlauncher

/**
 * Global animation switch (Settings → System → Animations). Off = transitions jump straight to their end:
 * less GPU work and battery. Also off when Android's own "Remove animations" is on.
 */
object Motion {
    @Volatile var userEnabled = true

    val on: Boolean get() = userEnabled && android.animation.ValueAnimator.areAnimatorsEnabled()
}
