package com.simtop.core.core

import kotlinx.coroutines.flow.Flow

/** Emits the current internet status on subscription and subsequent changes. */
fun interface NetworkStatus {
  fun online(): Flow<Boolean>
}
