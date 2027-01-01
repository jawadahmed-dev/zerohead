package app.zerohead.mobile.screens.spending

import androidx.compose.runtime.Composable
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

@Composable
fun CostsScreen(here: Here) = if (Zh.desk) DeskCosts(here) else PhoneCosts(here)
