package app.burrow.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.B00mApp
import app.burrow.android.data.AppEntry
import app.burrow.android.data.AppRepository
import app.burrow.android.data.Rules

/** Apps installed since Burrow last looked, waiting for Allow or Keep blocked. Hidden when there are none. */
@Composable
fun NewAppsCard(repo: AppRepository, apps: List<AppEntry>, rules: Rules, onOpen: (String) -> Unit) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    val pending by b00m.guard.pending.collectAsStateWithLifecycle()
    val byPkg = androidx.compose.runtime.remember(apps) { apps.associateBy { it.pkg } }
    val list = pending.asReversed().mapNotNull(byPkg::get)
    if (list.isEmpty()) return
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
        Column(Modifier.fillMaxWidth().background(t.groupedCard, RoundedCornerShape(Shape.group))) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconTile(Icons.Rounded.GppMaybe, t.warningForeground, t.warning)
                Column(Modifier.weight(1f)) {
                    Text(if (list.size == 1) "New app installed" else "${list.size} new apps installed", style = Type.bodyMedium, color = t.foreground)
                    Text("Decide if they get internet", style = Type.sm, color = t.foregroundSecondary)
                }
            }
            list.forEachIndexed { i, app ->
                if (i > 0) RowSeparator(66.dp)
                val blocked = app.pkg in rules.wifiBlocked && app.pkg in rules.dataBlocked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onOpen(app.pkg) }.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AppIcon(repo, app.pkg, 36.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (blocked) "Offline until you allow it" else "Online", style = Type.sm,
                            color = if (blocked) t.dangerForeground else t.foregroundSecondary, maxLines = 1)
                    }
                    PillButton(if (blocked) "Keep off" else "Block", t.selected, t.foreground) { b00m.guard.keepBlocked(app.pkg) }
                    PillButton("Allow", t.primary, t.onPrimary) { b00m.guard.allow(app.pkg) }
                }
            }
            Box(Modifier.heightIn(min = 8.dp))
        }
    }
}

/** Compact pill action, 40 dp tall with a 48 dp touch row around it. */
@Composable
private fun PillButton(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 40.dp).background(bg, CircleShape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.smMedium, color = fg, maxLines = 1)
    }
}
