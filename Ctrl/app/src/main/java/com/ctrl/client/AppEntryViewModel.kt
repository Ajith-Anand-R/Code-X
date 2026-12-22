package com.ctrl.client

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

sealed interface AppStartState {
    data object Loading : AppStartState
    data object NeedsPairing : AppStartState
    data object Paired : AppStartState
}

@HiltViewModel
class AppEntryViewModel @Inject constructor(
    registrationRepository: RegistrationRepository,
) : ViewModel() {

    val startState: StateFlow<AppStartState> = registrationRepository.pairedAdminFlow
        .map { paired ->
            if (paired != null) AppStartState.Paired else AppStartState.NeedsPairing
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppStartState.Loading
        )
}
