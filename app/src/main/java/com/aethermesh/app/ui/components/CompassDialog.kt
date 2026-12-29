package com.aethermesh.app.ui.components

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.net.Uri
import android.view.Surface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

data class CompassTarget(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val isSos: Boolean = false
)

@Composable
fun OfflineCompassDialog(
    target: CompassTarget,
    userLocation: Pair<Double, Double>?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    var azimuthDeg by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context, view) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rotSensor = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magSensor = sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        val gravity = FloatArray(3)
        val geomagnetic = FloatArray(3)
        val rMat = FloatArray(9)
        val remappedR = FloatArray(9)
        val orient = FloatArray(3)
        var hasGravity = false
        var hasMag = false

        fun updateAzimuthFromMatrix() {
            val rotation = view.display?.rotation ?: Surface.ROTATION_0
            val (axisX, axisY) = when (rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(rMat, axisX, axisY, remappedR)
            SensorManager.getOrientation(remappedR, orient)
            val deg = (Math.toDegrees(orient[0].toDouble()).toFloat() + 360f) % 360f
            azimuthDeg = deg
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rMat, event.values)
                        updateAzimuthFromMatrix()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(event.values, 0, gravity, 0, 3)
                        hasGravity = true
                        if (hasMag && SensorManager.getRotationMatrix(rMat, null, gravity, geomagnetic)) {
                            updateAzimuthFromMatrix()
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                        hasMag = true
                        if (hasGravity && SensorManager.getRotationMatrix(rMat, null, gravity, geomagnetic)) {
                            updateAzimuthFromMatrix()
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        if (sm != null) {
            if (rotSensor != null) {
                sm.registerListener(listener, rotSensor, SensorManager.SENSOR_DELAY_UI)
            } else {
                accelSensor?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
                magSensor?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            }
        }

        onDispose {
            sm?.unregisterListener(listener)
        }
    }

    val (distanceMeters, bearingDeg) = remember(userLocation, target) {
        if (userLocation == null) {
            null to null
        } else {
            val out = FloatArray(2)
            Location.distanceBetween(
                userLocation.first,
                userLocation.second,
                target.latitude,
                target.longitude,
                out
            )
            out[0] to ((out[1] + 360f) % 360f)
        }
    }

    val accentColor = if (target.isSos) MeshRed else MeshGreen
    val relativeAngle = if (bearingDeg != null) ((bearingDeg - azimuthDeg + 360f) % 360f) else -azimuthDeg
    val distanceLabel = when {
        distanceMeters == null -> stringResource(R.string.compass_no_fix)
        distanceMeters >= 1000f -> String.format(Locale.US, "%.2f km", distanceMeters / 1000f)
        else -> String.format(Locale.US, "%.0f m", distanceMeters)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MeshSurface,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_compass_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Explore, null, tint = accentColor, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = target.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("compass_close_button")) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.close), tint = MeshTextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Box(modifier = Modifier.size(210.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val radius = size.minDimension / 2f - 10f

                        drawCircle(
                            color = MeshVoid,
                            radius = radius,
                            center = center
                        )
                        drawCircle(
                            color = MeshBorder,
                            radius = radius,
                            center = center,
                            style = Stroke(width = 3f)
                        )
                        drawCircle(
                            color = accentColor.copy(alpha = 0.22f),
                            radius = radius * 0.65f,
                            center = center,
                            style = Stroke(width = 1.5f)
                        )

                        // Rotating north ticks
                        for (deg in 0 until 360 step 30) {
                            val rad = Math.toRadians((deg - azimuthDeg - 90f).toDouble())
                            val inner = if (deg % 90 == 0) radius * 0.80f else radius * 0.88f
                            val start = Offset(
                                center.x + (cos(rad) * inner).toFloat(),
                                center.y + (sin(rad) * inner).toFloat()
                            )
                            val end = Offset(
                                center.x + (cos(rad) * radius).toFloat(),
                                center.y + (sin(rad) * radius).toFloat()
                            )
                            drawLine(
                                color = if (deg == 0) MeshRed else MeshTextMuted,
                                start = start,
                                end = end,
                                strokeWidth = if (deg == 0) 5f else 2f
                            )
                        }

                        // Target bearing pointer arrow
                        rotate(degrees = relativeAngle, pivot = center) {
                            val arrow = Path().apply {
                                moveTo(center.x, center.y - radius * 0.72f)
                                lineTo(center.x - 18f, center.y + 16f)
                                lineTo(center.x, center.y + 2f)
                                lineTo(center.x + 18f, center.y + 16f)
                                close()
                            }
                            drawPath(arrow, color = accentColor)
                            drawCircle(color = Color.White, radius = 6f, center = center)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = distanceLabel,
                    style = MaterialTheme.typography.headlineSmall,
                    color = accentColor,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (bearingDeg != null) {
                        stringResource(R.string.compass_bearing_format, bearingDeg.toInt(), azimuthDeg.toInt())
                    } else {
                        stringResource(R.string.compass_heading_only, azimuthDeg.toInt())
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MeshCyan
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = String.format(Locale.US, "%.5f, %.5f", target.latitude, target.longitude),
                    style = MaterialTheme.typography.bodySmall,
                    color = MeshTextSecondary
                )

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = {
                        val uri = Uri.parse("geo:${target.latitude},${target.longitude}?q=${target.latitude},${target.longitude}(${Uri.encode(target.label)})")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = MeshVoid),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("compass_open_map_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.gps_open_map), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
