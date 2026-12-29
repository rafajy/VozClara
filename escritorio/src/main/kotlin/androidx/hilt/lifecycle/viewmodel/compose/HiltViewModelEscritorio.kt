package androidx.hilt.lifecycle.viewmodel.compose

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vozclara.escritorio.di.Inyector

/**
 * Sustituto de escritorio de hiltViewModel(): el ViewModel lo crea el Inyector del PC con su constructor @Inject y se
 * guarda en el ViewModelStore de la app (EstadoApp.almacenViewModels, dado por la ventana).
 */
@Composable
inline fun <reified VM : ViewModel> hiltViewModel(key: String? = null): VM =
    viewModel(key = key) { Inyector.crear(VM::class.java, emptyMap()) }
