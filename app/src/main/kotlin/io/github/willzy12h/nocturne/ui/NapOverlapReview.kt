package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.NapOverlap
import java.time.ZonedDateTime

@Composable
internal fun NapOverlapReview(start: ZonedDateTime, off: ZonedDateTime, starts: List<NapOverlap>,
    savingAuto: Boolean, dismiss: () -> Unit, approve: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.motion_clash_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.motion_clash_note))
                Text(stringResource(R.string.motion_clash_nap, Format.dayClock(start), Format.dayClock(off)))
                starts.forEachIndexed { index, item ->
                    Text(stringResource(R.string.motion_clash_start, item.name,
                        Format.dayClock(ZonedDateTime.parse(item.ticket.startsAt)), Format.dayClock(item.off)),
                        Modifier.testTag("nap-overlap-$index"))
                }
            }
        },
        confirmButton = {
            NocturneTextButton(onClick = approve, modifier = Modifier.testTag("nap-overlap-approve")) {
                Text(stringResource(if (savingAuto) R.string.motion_clash_save else R.string.motion_clash_schedule))
            }
        },
        dismissButton = {
            NocturneTextButton(onClick = dismiss, modifier = Modifier.testTag("nap-overlap-cancel")) {
                Text(stringResource(android.R.string.cancel))
            }
        })
}
