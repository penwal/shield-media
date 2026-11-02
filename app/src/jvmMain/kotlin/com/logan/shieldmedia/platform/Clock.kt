package com.logan.shieldmedia.platform

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val clockFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

/** A time of day in the PC's own format ("8:30 PM" or "20:30"). */
fun formatClock(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalTime().format(clockFormat)
