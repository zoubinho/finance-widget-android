package dev.marketwidget.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.marketwidget.R
import dev.marketwidget.app.MainActivity
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.FetchFailure
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import kotlin.math.roundToInt

// ---- constants ----

private val Pad = 12.dp
private val Gap = 6.dp
private val HeaderHeight = 36.dp
private val PriceHeight = 30.dp
private val ChipsHeight = 26.dp
private val StatsHeight = 30.dp

/**
 * Set on unselected rows and chips instead of leaving the background unset. The launcher reapplies
 * widget updates onto its existing views, so an unset background would keep the previous highlight.
 */
private val Transparent: ColorProvider = ColorProvider(Color.Transparent)

/** List row rough height (two lines + padding), used to keep some rows visible under the chart. */
private val RowHeight = 44.dp

@Composable
private fun changeColor(value: Double?): ColorProvider = when {
    value == null || value == 0.0 -> GlanceTheme.colors.onSurfaceVariant
    value > 0 -> LocalMarketPalette.current.up
    else -> LocalMarketPalette.current.down
}

/** Stale data (spec): price, change and chart go grey. */
@Composable
private fun priceColor(stale: Boolean): ColorProvider =
    if (stale) GlanceTheme.colors.outline else GlanceTheme.colors.onSurface

@Composable
private fun changeColor(value: Double?, stale: Boolean): ColorProvider =
    if (stale) GlanceTheme.colors.outline else changeColor(value)

@Composable
private fun rootModifier(padding: Dp = Pad): GlanceModifier = GlanceModifier
    .fillMaxSize()
    .appWidgetBackground()
    .background(GlanceTheme.colors.widgetBackground)
    .cornerRadius(android.R.dimen.system_app_widget_background_radius)
    .padding(padding)

/** Normal weight is left unset: each explicit weight adds a span to the text sent to the launcher. */
private fun style(color: ColorProvider, size: TextUnit, bold: Boolean = false) =
    TextStyle(color = color, fontSize = size, fontWeight = if (bold) FontWeight.Bold else null)

// ---- entry ----

/**
 * Composed once per size the launcher reports (exact mode). [LocalSize] is the real size, used for
 * every dimension; the tuned [design] size it falls on picks the bucket and the fixed choices.
 */
@Composable
fun MarketWidgetContent(model: WidgetModel) {
    val size = LocalSize.current
    if (model.rows.isEmpty()) {
        EmptyState()
        return
    }
    val design = WidgetLayout.designFor(size)
    val rowCap = WidgetLayout.rowCap(WidgetLayout.reportedSizes(LocalAppWidgetOptions.current))
    when (WidgetLayout.bucketFor(design)) {
        LayoutBucket.SMALL -> SmallLayout(model, size)
        LayoutBucket.TALL -> TallLayout(model, design, size, rowCap)
        LayoutBucket.WIDE -> WideLayout(model, design, size, rowCap)
    }
}

// ---- layouts ----

/** ~2x2: symbol, price, % change, 1D sparkline. Tapping anywhere cycles to the next symbol. */
@Composable
private fun SmallLayout(model: WidgetModel, size: DpSize) {
    val c = GlanceTheme.colors
    val q = model.focused
    val sym = model.focusedSymbol.orEmpty()
    val pad = 10.dp
    val sparkHeight = (size.height - pad * 2 - 20.dp - 28.dp).coerceAtLeast(24.dp)

    Column(rootModifier(pad).clickable(actionRunCallback<CycleSymbolAction>())) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(q?.shortName ?: sym, style = style(c.onSurface, 13.sp, bold = true), maxLines = 1, modifier = GlanceModifier.defaultWeight())
            Text(Format.percent(q?.changePercent), style = style(changeColor(q?.change, model.stale), 12.sp, bold = true), maxLines = 1)
        }
        Text(Format.price(sym, q?.price), style = style(priceColor(model.stale), 20.sp, bold = true), maxLines = 1)
        ChartImage(
            series = model.sparkline,
            quote = q,
            range = ChartRange.D1,
            failure = model.sparklineFailure,
            stale = model.stale,
            width = size.width - pad * 2,
            height = sparkHeight,
            modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
        )
    }
}

/** Narrow and tall (cover screen): focus panel on top, scrollable list below. */
@Composable
private fun TallLayout(model: WidgetModel, design: DpSize, size: DpSize, rowCap: Int) {
    val contentWidth = size.width - Pad * 2
    val showStats = design.height >= 360.dp
    // Header, price, chips (+ their gap), stats, and the gaps above the chart, chips, stats and list.
    val fixed = HeaderHeight + PriceHeight + ChipsHeight + Gap * 4 + (if (showStats) StatsHeight + Gap * 2 else 0.dp)
    // The chart takes what is left after keeping about two and a half list rows visible.
    val chartHeight = (size.height - Pad * 2 - fixed - RowHeight * 2.5f).coerceIn(48.dp, 200.dp)

    // Glance caps a Column at 10 children, so gaps are top padding rather than Spacers.
    Column(rootModifier()) {
        FocusHeader(model)
        PriceLine(model, large = design.width - Pad * 2 >= 240.dp)
        Box(GlanceModifier.fillMaxWidth().padding(top = Gap)) {
            ChartImage(
                model.series, model.focused, model.range, model.seriesFailure, model.stale, contentWidth, chartHeight,
                GlanceModifier.fillMaxWidth().height(chartHeight), probe = model.probe, tappable = true,
            )
        }
        RangeChips(model.range, GlanceModifier.padding(top = Gap))
        if (showStats) Stats(model, GlanceModifier.padding(top = Gap))
        Box(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = Gap)) {
            WatchList(model, rowCap, GlanceModifier.fillMaxSize())
        }
    }
}

/** Wide (unfolded): focus panel on the left (~60%), list on the right. */
@Composable
private fun WideLayout(model: WidgetModel, design: DpSize, size: DpSize, rowCap: Int) {
    val listWidth = size.width * 0.4f - Pad
    val focusWidth = size.width - Pad * 2 - listWidth - 10.dp
    val showStats = design.height >= 260.dp
    val fixed = HeaderHeight + PriceHeight + ChipsHeight + Gap * 3 + (if (showStats) StatsHeight + Gap else 0.dp)
    val chartHeight = (size.height - Pad * 2 - fixed).coerceAtLeast(40.dp)

    Row(rootModifier()) {
        Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
            FocusHeader(model)
            PriceLine(model, large = true)
            Spacer(GlanceModifier.height(Gap))
            // Takes whatever height is left, so a widget taller than its bucket still fills.
            ChartImage(
                model.series, model.focused, model.range, model.seriesFailure, model.stale, focusWidth, chartHeight,
                GlanceModifier.fillMaxWidth().defaultWeight(), probe = model.probe, tappable = true,
            )
            RangeChips(model.range, GlanceModifier.padding(top = Gap))
            if (showStats) Stats(model, GlanceModifier.padding(top = Gap))
        }
        Spacer(GlanceModifier.width(10.dp))
        WatchList(model, rowCap, GlanceModifier.width(listWidth).fillMaxHeight())
    }
}

@Composable
private fun EmptyState() {
    val c = GlanceTheme.colors
    Column(
        rootModifier(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Watchlist is empty", style = style(c.onSurface, 14.sp, bold = true))
        Spacer(GlanceModifier.height(8.dp))
        SettingsButton()
    }
}

// ---- focus panel pieces ----

@Composable
private fun FocusHeader(model: WidgetModel) {
    val c = GlanceTheme.colors
    val q = model.focused
    // Name first, in bold; the ticker and currency under it. Before the first quote: the ticker.
    val name = q?.shortName
    val title = name ?: model.focusedSymbol ?: Format.MISSING
    val subtitle = listOfNotNull(model.focusedSymbol.takeIf { name != null }, q?.currency)
        .joinToString(" · ").ifEmpty { Format.MISSING }
    val asOf = model.asOfMillis?.let { "as of " + Format.asOf(it) }.orEmpty()

    Row(GlanceModifier.fillMaxWidth().height(HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight()) {
            Text(title, style = style(c.onSurface, 16.sp, bold = true), maxLines = 1)
            Text(subtitle, style = style(c.onSurfaceVariant, 11.sp), maxLines = 1)
        }
        Text(asOf, style = style(if (model.stale) c.outline else c.onSurfaceVariant, 10.sp), maxLines = 1)
        SettingsButton()
    }
}

/** The only widget element allowed to open an activity. */
@Composable
private fun SettingsButton() {
    Image(
        provider = ImageProvider(R.drawable.ic_edit),
        contentDescription = "Edit watchlist",
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
        modifier = GlanceModifier
            .size(32.dp)
            .cornerRadius(16.dp)
            .clickable(actionStartActivity(MainActivity.intentFor(LocalContext.current, LocalAppWidgetId.current)))
            .padding(7.dp),
    )
}

@Composable
private fun PriceLine(model: WidgetModel, large: Boolean) {
    val c = GlanceTheme.colors
    val q = model.focused
    val sym = model.focusedSymbol.orEmpty()
    val color = changeColor(q?.change, model.stale)
    Row(GlanceModifier.fillMaxWidth().height(PriceHeight), verticalAlignment = Alignment.CenterVertically) {
        Text(
            Format.price(sym, q?.price),
            style = style(priceColor(model.stale), if (large) 24.sp else 20.sp, bold = true),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(Format.percent(q?.changePercent), style = style(color, 13.sp, bold = true), maxLines = 1)
            Text(Format.change(sym, q?.change), style = style(color, 11.sp), maxLines = 1)
        }
    }
}

@Composable
private fun RangeChips(selected: ChartRange, modifier: GlanceModifier = GlanceModifier) {
    val c = GlanceTheme.colors
    Row(modifier.fillMaxWidth().height(ChipsHeight + Gap), verticalAlignment = Alignment.CenterVertically) {
        ChartRange.entries.forEachIndexed { i, range ->
            val isSelected = range == selected
            val base = GlanceModifier
                .defaultWeight()
                .height(ChipsHeight)
                .cornerRadius(13.dp)
            Box(
                modifier = base
                    .background(if (isSelected) c.primary else Transparent)
                    .clickable(actionRunCallback<SetRangeAction>(actionParametersOf(WidgetParams.Range to range.name))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    range.label,
                    style = style(if (isSelected) c.onPrimary else c.onSurfaceVariant, 12.sp, bold = isSelected),
                    maxLines = 1,
                )
            }
            if (i < ChartRange.entries.lastIndex) Spacer(GlanceModifier.width(4.dp))
        }
    }
}

@Composable
private fun Stats(model: WidgetModel, modifier: GlanceModifier = GlanceModifier) {
    val q = model.focused
    val sym = model.focusedSymbol.orEmpty()
    Row(modifier.fillMaxWidth().height(StatsHeight + Gap)) {
        Stat("Day", Format.range(sym, q?.dayLow, q?.dayHigh), GlanceModifier.defaultWeight())
        Stat("52W", Format.range(sym, q?.fiftyTwoWeekLow, q?.fiftyTwoWeekHigh), GlanceModifier.defaultWeight())
        Stat("Vol", Format.volume(q?.volume), GlanceModifier.defaultWeight())
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: GlanceModifier) {
    val c = GlanceTheme.colors
    Column(modifier) {
        Text(label, style = style(c.onSurfaceVariant, 10.sp), maxLines = 1)
        Text(value, style = style(c.onSurface, 11.sp), maxLines = 1)
    }
}

@Composable
private fun ChartImage(
    series: PriceSeries?,
    quote: Quote?,
    range: ChartRange,
    failure: FetchFailure?,
    stale: Boolean,
    width: Dp,
    height: Dp,
    modifier: GlanceModifier,
    probe: ChartProbe? = null,
    /** Cover the chart with tap zones that mark a data point (focus panel only, not the 2x2). */
    tappable: Boolean = false,
) {
    if (series == null || series.points.size < 2) {
        val c = GlanceTheme.colors
        Column(modifier, verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                series != null -> Text("Too few ${range.label} prices to draw", style = style(c.onSurfaceVariant, 11.sp))
                failure != null -> {
                    Text("${range.label} chart did not load", style = style(c.onSurfaceVariant, 11.sp, bold = true), maxLines = 1)
                    Text(failure.reason, style = style(c.onSurfaceVariant, 10.sp), maxLines = 2)
                }
                quote == null -> Text("Loading…", style = style(c.onSurfaceVariant, 11.sp))
                else -> Text("Loading ${range.label} chart…", style = style(c.onSurfaceVariant, 11.sp), maxLines = 1)
            }
        }
        return
    }
    val density = LocalContext.current.resources.displayMetrics.density
    val widthPx = (width.value * density).roundToInt()
    val heightPx = (height.value * density).roundToInt()
    val palette = LocalMarketPalette.current.chart
    val lineColor = when {
        stale -> palette.stale
        series.isUp(quote) -> palette.up
        else -> palette.down
    }
    // The off-range "prev" label needs room; the 2x2 sparkline goes without it.
    val baselineLabel = series.baseline?.takeIf { height >= 64.dp }?.let { "prev " + Format.price(series.symbol, it) }
    val times = series.points.map { it.epochSec }
    val values = series.points.map { it.close }
    val mark = probe?.let { p ->
        val i = ChartGeometry.nearestIndex(ChartGeometry.xFractions(times, series.sessionStartSec, series.sessionEndSec), p.x)
        val change = ChartProbe.changeToLatest(values[i], values.last())
        ProbeMark(
            index = i,
            value = Format.price(series.symbol, values[i]),
            change = Format.percent(change),
            up = (change ?: 0.0) >= 0,
            time = Format.probeTime(times[i], series.range),
        )
    }
    val bitmap = remember(series, widthPx, heightPx, lineColor, palette, mark) {
        ChartRenderer.render(
            times = times,
            values = values,
            baseline = series.baseline,
            sessionStart = series.sessionStartSec,
            sessionEnd = series.sessionEndSec,
            widthPx = widthPx,
            heightPx = heightPx,
            density = density,
            lineColor = lineColor,
            palette = palette,
            baselineLabel = baselineLabel,
            probe = mark,
        )
    }
    val description = "${series.symbol} ${series.range.label} chart" +
        mark?.let { ", ${it.value} at ${it.time}, ${it.change} to latest" }.orEmpty()
    if (!tappable) {
        Image(ImageProvider(bitmap), description, modifier, contentScale = ContentScale.FillBounds)
        return
    }
    Box(modifier) {
        Image(ImageProvider(bitmap), description, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        ChartTapZones()
    }
}

/**
 * [ChartProbe.STRIPS] invisible zones side by side over the chart: a widget learns only which view
 * was tapped, not where. Grouped by 4 because Glance allows at most 10 children per Row. Every
 * view here is repeated in each responsive layout of the one update sent to the launcher, which
 * Android drops above ~500 KB: hence 16 zones (a fingertip is wider than that anyway) and no
 * per-zone labels (the chart's own description carries the value).
 */
@Composable
private fun ChartTapZones() {
    val perGroup = 4
    Row(GlanceModifier.fillMaxSize()) {
        repeat(ChartProbe.STRIPS / perGroup) { g ->
            Row(GlanceModifier.defaultWeight().fillMaxHeight()) {
                repeat(perGroup) { k ->
                    val strip = g * perGroup + k
                    Box(
                        GlanceModifier
                            .defaultWeight()
                            .fillMaxHeight()
                            .clickable(actionRunCallback<ProbeChartAction>(actionParametersOf(WidgetParams.Strip to strip))),
                    ) {}
                }
            }
        }
    }
}

// ---- list ----

/**
 * Every row is sent to the launcher in each size's layout, so past [rowCap] rows (the Fold
 * launcher reports 4 to 5 sizes: about 11 rows) the list ends with a count of the rest instead.
 */
@Composable
private fun WatchList(model: WidgetModel, rowCap: Int, modifier: GlanceModifier) {
    val shown = if (model.rows.size > rowCap) model.rows.take(rowCap - 1) else model.rows
    val hidden = model.rows.size - shown.size
    LazyColumn(modifier) {
        items(shown, itemId = { it.symbol.hashCode().toLong() }) { row ->
            WatchRowView(row, focused = row.symbol == model.focusedSymbol)
        }
        if (hidden > 0) {
            item(itemId = MORE_ROW_ID) {
                Text(
                    "+$hidden more in the app",
                    style = style(GlanceTheme.colors.onSurfaceVariant, 11.sp),
                    modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

// Outside the Int range of the symbol hash codes used for the rows.
private const val MORE_ROW_ID = Int.MIN_VALUE - 1L

/**
 * Kept lean: a row is repeated in every size's layout of the update, about 4 KB each. Only the
 * focused row gets rounded corners (others are transparent); the price column has no line cap
 * since a wrap-content column never squeezes its text.
 */
@Composable
private fun WatchRowView(row: WatchRow, focused: Boolean) {
    val c = GlanceTheme.colors
    val q = row.quote
    val primaryText = if (focused) c.onSecondaryContainer else c.onSurface
    val base = if (focused) GlanceModifier.fillMaxWidth().cornerRadius(12.dp) else GlanceModifier.fillMaxWidth()
    Row(
        modifier = base
            .background(if (focused) c.secondaryContainer else Transparent)
            .clickable(actionRunCallback<SelectSymbolAction>(actionParametersOf(WidgetParams.Symbol to row.symbol)))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Name first, in bold; the ticker under it. Before the first quote: the ticker, then "—".
        val name = q?.shortName
        Column(GlanceModifier.defaultWeight()) {
            Text(name ?: row.symbol, style = style(primaryText, 13.sp, bold = true), maxLines = 1)
            Text(if (name != null) row.symbol else Format.MISSING, style = style(c.onSurfaceVariant, 11.sp), maxLines = 1)
        }
        Column(GlanceModifier.padding(start = 6.dp), horizontalAlignment = Alignment.End) {
            Text(Format.price(row.symbol, q?.price), style = style(primaryText, 13.sp))
            Text(Format.percent(q?.changePercent), style = style(changeColor(q?.change), 11.sp, bold = true))
        }
    }
}
