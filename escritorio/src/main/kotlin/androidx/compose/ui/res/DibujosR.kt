package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import com.vozclara.escritorio.recursos.TablaR

/** Sustitutos de escritorio de painterResource / vectorResource con los enteros R.drawable.x del código compartido. */
@Composable
fun painterResource(id: Int): Painter = org.jetbrains.compose.resources.painterResource(TablaR.drawable[id])

@Composable
fun ImageVector.Companion.vectorResource(id: Int): ImageVector = org.jetbrains.compose.resources.vectorResource(TablaR.drawable[id])
