                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        content.addView(bassSlider)

        content.addView(TextView(this).apply {
            text = "EQUALIZER"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(3))
        })
        val range = eq.bandLevelRange
        val bandCount = eq.numberOfBands.toInt()
        for (bandIndex in 0 until bandCount) {
            val band = bandIndex.toShort()
            val frequency = try { eq.getCenterFreq(band) / 1000 } catch (_: Exception) { 0 }
            val label = TextView(this).apply {
                text = "$frequency Hz"
                textSize = 11f
                setTextColor(MUTED)
            }
            content.addView(label)
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            val slider = SeekBar(this).apply {
                max = (maxLevel - minLevel).coerceAtLeast(1)
                progress = try { (eq.getBandLevel(band).toInt() - minLevel).coerceIn(0, max) } catch (_: Exception) { max / 2 }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) try {
                            eq.setBandLevel(band, (progress + minLevel).toShort())
                            eq.enabled = true
                        } catch (_: Exception) {}
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            content.addView(slider)
        }

        android.app.AlertDialog.Builder(this)
            .setTitle("Equalizer & Bass Boost")
            .setView(scroll)
            .setPositiveButton("Selesai", null)
            .setNeutralButton("Matikan efek", null)
            .show().apply {
                getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    try { eq.enabled = false } catch (_: Exception) {}
                    try { bassEffect?.enabled = false } catch (_: Exception) {}
                    Toast.makeText(this@MainActivity, "Equalizer dan Bass Boost dimatikan", Toast.LENGTH_SHORT).show()
                }
            }
    }

    /** Full-screen-style Now Playing dialog with artwork and dedicated transport controls. */
    private fun showFullNowPlaying() {
        val c = controller
        val item = c?.currentMediaItem
        if (c == null || item == null) {
            Toast.makeText(this, "Belum ada lagu yang diputar.", Toast.LENGTH_SHORT).show()
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(12), dp(22), dp(8))
        }
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)
            val current = songs.firstOrNull { it.uri == item.localConfiguration?.uri }
            if (current != null) setImageURI(albumArt(current.id))
        }
        panel.addView(art, LinearLayout.LayoutParams(dp(250), dp(250)))
        panel.addView(TextView(this).apply {
            text = item.mediaMetadata.title ?: "Muiz Music"
            textSize = 20f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(18), 0, dp(3))
        })
        panel.addView(TextView(this).apply {
            text = item.mediaMetadata.artist ?: "Artis tidak diketahui"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(MUTED)
        })
        val seek = SeekBar(this).apply {
            max = 1000
            progress = if (c.duration > 0) (c.currentPosition * 1000 / c.duration).toInt() else 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (c.duration > 0) c.seekTo(c.duration * (progress / 1000L))
                }
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
            })
        }
        panel.addView(seek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        buttons.addView(control("⏮") { c.seekToPreviousMediaItem() })
        buttons.addView(control(if (c.isPlaying) "Ⅱ" else "▶") { if (c.isPlaying) c.pause() else c.play() })
        buttons.addView(control("⏭") { c.seekToNextMediaItem() })
        panel.addView(buttons)
        android.app.AlertDialog.Builder(this)
            .setTitle("NOW PLAYING")
            .setView(panel)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun duration(ms: Long): String {
        if (ms <= 0) return "0:00"
        return "%d:%02d".format(ms / 60000, (ms / 1000) % 60)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "muiz_music"
