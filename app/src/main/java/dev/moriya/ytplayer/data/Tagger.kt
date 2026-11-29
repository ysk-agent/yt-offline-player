package dev.moriya.ytplayer.data

/**
 * tagger-v0.1-rules: the first candidate generator for local videos.
 *
 * Rule-based over the title and channel text only (the candidate
 * source chosen for v1 in docs/explicit-signals-events.md; subtitles
 * join once a subtitle source exists). Scores are heuristic:
 *
 * - a keyword hit in the CHANNEL name is a strong signal (0.90):
 *   a channel's identity is close to a topic label;
 * - title hits start at 0.55 and gain 0.15 per additional distinct
 *   keyword for the same tag, capped at 0.95.
 *
 * Candidates at or above [AUTO_THRESHOLD] are auto-applied (and can
 * be removed by the user, which is recorded as a hard negative);
 * the rest are only presented in the tag sheet.
 */
object Tagger {
    const val MODEL = "tagger-v0.1-rules"
    const val AUTO_THRESHOLD = 0.75

    private val RULES: List<Pair<String, List<String>>> = listOf(
        "料理" to listOf(
            "料理", "レシピ", "ご飯", "丼", "カレー", "ラーメン", "寿司",
            "チヂミ", "ドリア", "豚汁", "ハンバーグ", "ジェノベーゼ",
            "パスタ", "中華", "シェフ", "キッチン", "食堂", "グルメ",
            "魚料理", "肉料理", "作り方", "レシピ動画",
        ),
        "投資" to listOf(
            "投資", "株", "ETF", "半導体", "決算", "日経", "指数",
            "マーケット", "相場", "ポートフォリオ", "配当",
        ),
        "経済" to listOf(
            "経済", "金融", "FOMC", "金利", "インフレ", "為替", "円安", "円高",
        ),
        "音楽" to listOf(
            "音楽", "ライブ", "弾き語り", "カバー曲", "歌ってみた", "MV", "コンサート",
        ),
        "ゲーム" to listOf(
            "ゲーム", "実況プレイ", "プレイ動画", "攻略",
        ),
        "テクノロジー" to listOf(
            "AI", "プログラミング", "Android", "iPhone", "ガジェット", "PC", "スマホ",
        ),
        "スポーツ" to listOf(
            "野球", "サッカー", "ゴルフ", "筋トレ", "テニス", "マラソン",
        ),
        "旅行" to listOf(
            "旅行", "温泉", "ホテル", "絶景", "観光",
        ),
        "ニュース" to listOf(
            "ニュース", "速報", "解説", "記者会見",
        ),
    )

    fun candidatesFor(video: VideoEntity): List<TagCandidate> {
        val title = video.title
        val channel = video.channel ?: ""
        val out = ArrayList<TagCandidate>()
        for ((tag, keywords) in RULES) {
            val titleHits = keywords.count { title.contains(it) }
            val channelHit = keywords.any { channel.contains(it) }
            if (titleHits == 0 && !channelHit) continue
            var score = when {
                channelHit && titleHits > 0 -> 0.95
                channelHit -> 0.90
                else -> 0.55 + 0.15 * (titleHits - 1)
            }
            if (score > 0.95) score = 0.95
            out += TagCandidate(tag, score)
        }
        return out.sortedByDescending { it.score }.take(8)
    }
}
