package com.example.ui.editor.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.validation.MyInstantsUrlValidator
import com.example.domain.validation.UrlValidationResult

@Composable
fun MyInstantsDialog(
    isFetching: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onFetchUrl: (String) -> Unit
) {
    var urlInput by remember { mutableStateOf("") }
    val localValidation = remember(urlInput) {
        if (urlInput.isBlank()) null
        else MyInstantsUrlValidator.validateUserInputUrl(urlInput)
    }

    AlertDialog(
        onDismissRequest = { if (!isFetching) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Rounded.Link,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.myinstants_dialog_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.myinstants_dialog_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    enabled = !isFetching,
                    label = { Text(stringResource(R.string.myinstants_url_label)) },
                    placeholder = { Text(stringResource(R.string.myinstants_url_placeholder)) },
                    singleLine = true,
                    isError = localValidation is UrlValidationResult.Invalid,
                    supportingText = {
                        when {
                            localValidation is UrlValidationResult.Invalid -> {
                                Text(
                                    text = localValidation.reason,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            !errorMessage.isNullOrBlank() -> {
                                Text(
                                    text = errorMessage,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("myinstants_url_input")
                )

                if (isFetching) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.myinstants_fetching),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onFetchUrl(urlInput.trim()) },
                enabled = !isFetching && localValidation is UrlValidationResult.Valid,
                modifier = Modifier.testTag("myinstants_fetch_button")
            ) {
                Text(stringResource(R.string.action_fetch_sound))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isFetching,
                modifier = Modifier.testTag("myinstants_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
