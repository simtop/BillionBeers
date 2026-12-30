package com.simtop.foundation.graph

import org.gradle.api.provider.MapProperty

abstract class ModuleGraphOptions {
  /** Schema 1 tier to registered task names. Unmapped tiers stay empty. */
  abstract val verificationTasks: MapProperty<String, Set<String>>
}
