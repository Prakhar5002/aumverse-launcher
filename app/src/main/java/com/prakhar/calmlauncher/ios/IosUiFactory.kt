package com.prakhar.calmlauncher.ios

import com.prakhar.calmlauncher.HomeUi
import com.prakhar.calmlauncher.Shell

object IosUiFactory {
    fun create(shell: Shell): HomeUi = IosUi(shell)
}
