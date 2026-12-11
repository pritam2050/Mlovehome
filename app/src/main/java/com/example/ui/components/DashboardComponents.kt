package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bed
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.Room

@Composable
fun RoomFilter(
    rooms: List<Room>,
    selectedRoomId: String?,
    onSelectRoom: (String?) -> Unit,
    onAddRoomClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "all_rooms") {
            FilterChip(
                selected = selectedRoomId == null,
                onClick = { onSelectRoom(null) },
                label = { Text("All Rooms") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Home,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.testTag("room_chip_all"),
            )
        }
        items(rooms, key = { it.roomId }) { room ->
            FilterChip(
                selected = selectedRoomId == room.roomId,
                onClick = { onSelectRoom(room.roomId) },
                label = { Text(room.name) },
                leadingIcon = {
                    Icon(
                        imageVector = roomIconForName(room.icon),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.testTag("room_chip_${room.roomId}"),
            )
        }
        item(key = "add_room") {
            FilterChip(
                selected = false,
                onClick = onAddRoomClick,
                label = { Text("New Room") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Create new room",
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.testTag("add_room_chip"),
            )
        }
    }
}

fun roomIconForName(icon: String): ImageVector {
    return when (icon.lowercase()) {
        "weekend", "living" -> Icons.Filled.Weekend
        "bed", "bedroom" -> Icons.Filled.Bed
        "kitchen" -> Icons.Filled.Kitchen
        "computer", "office", "study" -> Icons.Filled.Computer
        "board", "lab", "garage" -> Icons.Filled.DeveloperBoard
        else -> Icons.Filled.Home
    }
}
