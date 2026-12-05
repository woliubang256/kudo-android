package com.kudo.android.ui.account

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kudo.android.data.SavedLoginAccount
import com.kudo.android.ui.components.CommunityIconButton
import com.kudo.android.ui.components.CommunityRadio
import com.kudo.android.ui.components.liquid.LiquidModal
import com.kudo.android.ui.components.liquid.LiquidModalAction
import com.kudo.android.ui.theme.LocalDisplaySettings
import com.kyant.backdrop.Backdrop

@Composable
internal fun SavedLoginDialogs(visibility: MutableTransitionState<Boolean>, backdrop: Backdrop,
    accounts: List<SavedLoginAccount>, selectedId: Int?, error: String?, operationError: String?, deleting: SavedLoginAccount?, clearAll: Boolean,
    busy: Boolean, selectionEnabled: Boolean, dismiss: () -> Unit, select: (Int) -> Unit, requestDelete: (SavedLoginAccount?) -> Unit, remove: () -> Unit) {
    if (!visibility.currentState && !visibility.targetState) return
    val confirming = deleting != null || clearAll
    val title = if (clearAll) "清除已保存账号？" else if (deleting != null) "删除已保存账号？" else "已保存账号"
    LiquidModal(visibility, title, !confirming, backdrop, LocalDisplaySettings.current.glass, dismiss,
        showTitle = true, dismissEnabled = !busy, actions = {
            if (confirming) {
                LiquidModalAction("取消", dismiss, Modifier.weight(1f))
                LiquidModalAction("删除", remove, Modifier.weight(1f), primary = true)
            }
        }) {
        operationError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (confirming) {
            deleting?.let { Text(it.username, style = MaterialTheme.typography.bodyLarge) }
            Text("删除后，下次需要重新输入账号密码。", style = MaterialTheme.typography.bodyMedium)
        } else {
            if (accounts.isEmpty() && operationError == null) Text(error ?: "暂无已保存账号", style = MaterialTheme.typography.bodyMedium)
            accounts.forEach { account ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(enabled = !busy && selectionEnabled, role = Role.Button) { select(account.id) }
                        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CommunityRadio(account.id == selectedId, enabled = selectionEnabled)
                        Text(account.username, style = MaterialTheme.typography.bodyLarge)
                    }
                    CommunityIconButton(Icons.Rounded.DeleteOutline, "删除已保存账号 ${account.username}", { requestDelete(account) }, enabled = !busy)
                }
            }
            if (error != null) Text("清除已保存账号", Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button) { requestDelete(null) }
                .padding(vertical = 14.dp), color = MaterialTheme.colorScheme.error)
        }
    }
}
