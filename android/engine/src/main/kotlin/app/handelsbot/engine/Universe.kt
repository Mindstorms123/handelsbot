package app.handelsbot.engine

/** Start-Werteliste: 8 große, günstige ETFs/ETCs. In der App später änderbar. */
object Universe {
    val default = listOf(
        Instrument("IE00B4L5Y983", "MSCI World"),
        Instrument("IE00B5BMR087", "S&P 500"),
        Instrument("IE00B53SZB19", "Nasdaq 100"),
        Instrument("DE0002635307", "STOXX Europe 600"),
        Instrument("DE0005933931", "DAX"),
        Instrument("IE00BKM4GZ66", "Schwellenländer (EM IMI)"),
        Instrument("DE000A0S9GB0", "Xetra-Gold"),
        Instrument("IE00BF4RFH31", "World Small Cap"),
    )
    const val BENCHMARK = "IE00B4L5Y983"
}
