package com.personal.pyeongnaecommute.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.personal.pyeongnaecommute.data.CommuteDirection
import java.net.URLEncoder
import java.util.Locale

object NaverMapLauncher {

    private const val NAVER_MAP_PACKAGE = "com.nhn.android.nmap"

    fun openCarRoute(context: Context, direction: CommuteDirection = CommuteDirection.MORNING) {
        val sName = URLEncoder.encode(direction.startName, "UTF-8")
        val dName = URLEncoder.encode(direction.goalName, "UTF-8")
        val appName = URLEncoder.encode(context.packageName, "UTF-8")

        val nmapUri = Uri.parse(
            String.format(
                Locale.US,
                "nmap://route/car?slat=%.6f&slng=%.6f&sname=%s&dlat=%.6f&dlng=%.6f&dname=%s&appname=%s",
                direction.startLat,
                direction.startLng,
                sName,
                direction.goalLat,
                direction.goalLng,
                dName,
                appName
            )
        )

        val appIntent = Intent(Intent.ACTION_VIEW, nmapUri).apply {
            setPackage(NAVER_MAP_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            context.startActivity(appIntent)
            return
        } catch (_: Exception) {
            // Fall through
        }

        try {
            val marketIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=$NAVER_MAP_PACKAGE")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(marketIntent)
        } catch (_: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://map.naver.com/")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
        }
    }
}
