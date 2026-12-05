package net.golistgo.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal enum class FeedbackSeverity {
    SUCCESS,
    WARNING,
    ERROR,
    INFO
}

internal data class FeedbackMessage(
    val text: String,
    val severity: FeedbackSeverity
)

@Composable
internal fun Feedback(
    message: FeedbackMessage,
    modifier: Modifier = Modifier
) {
    val colours = MaterialTheme.colorScheme

    val background = when (message.severity) {
        FeedbackSeverity.SUCCESS -> colours.primaryContainer
        FeedbackSeverity.WARNING -> colours.tertiaryContainer
        FeedbackSeverity.ERROR -> colours.errorContainer
        FeedbackSeverity.INFO -> colours.surfaceVariant
    }

    val foreground = when (message.severity) {
        FeedbackSeverity.SUCCESS -> colours.onPrimaryContainer
        FeedbackSeverity.WARNING -> colours.onTertiaryContainer
        FeedbackSeverity.ERROR -> colours.onErrorContainer
        FeedbackSeverity.INFO -> colours.onSurfaceVariant
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = background,
        contentColor = foreground
    ) {
        Text(
            text = message.text,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

internal fun InvitationDeliveryResult.toFeedback(): FeedbackMessage =
    if (emailAccepted) {
        FeedbackMessage(
            "Invitation sent",
            FeedbackSeverity.SUCCESS
        )
    } else {
        FeedbackMessage(
            "Invitation saved, but email delivery could not be confirmed",
            FeedbackSeverity.WARNING
        )
    }
