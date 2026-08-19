package com.genericbug

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import android.util.Log

class GenericBugModule : Module() {
  private val LOG_TAG = "GenericBugModule"

  override fun definition() = ModuleDefinition {
    Name("GenericBug")

    // Plain synchronous Function() with one parameter and an implicit Unit
    // return (no explicit `return@Function`). This crashes at app startup,
    // during native module registration, before any JS runs. See
    // BUG_REPORT.md for the full writeup, including a workaround.
    Function("doSomething") { input: String ->
      Log.d(LOG_TAG, "doSomething: $input")
      // Uncomment this line to resolve the issue
      // return@Function Unit
    }
  }
}
