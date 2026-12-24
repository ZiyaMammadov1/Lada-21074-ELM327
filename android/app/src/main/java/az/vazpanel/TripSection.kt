package az.vazpanel

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent

/**
 * Trip bolmesi: dord ayri hisse. Her biri oz ekrani ve oz host interfeysi ile isleyir,
 * bu sinif yalniz tablari cekir ve toxunmani secilmis hisseye otururur.
 */
class TripSection(private val d: DashView, private val host: TripHost) {
    val trips = TripsView(d, host)
    val places = PlacesView(d, host)
    val roads = RoadsView(d, host)
    val car = ParkView(d, host)
    var tab = 0; private set
    private val views: List<SectionView> = listOf(trips, places, roads, car)
    private val names = listOf("Gedişlər", "Yerlər", "Yollar", "Maşın")
    private val current get() = views[tab]

    /** Yerler ve yollarin ortaq menbeyi. */
    var book: RouteBook
        get() = roads.book
        set(v) { roads.book = v; places.book = v }

    fun select(i: Int) {
        if (tab != i) current.back()
        tab = i
        if (i == 1 || i == 2) host.loadRoutes()
        d.invalidate()
    }

    /** Yuxaridaki tablar: hemise gorunur. */
    fun title(c: Canvas) {
        for ((i, s) in names.withIndex()) {
            val x = 84f + i * 104f
            d.rr(c, x, 16f, x + 100f, 48f, 10f, if (tab == i) withAlpha(Pal.green, 0.22f) else android.graphics.Color.rgb(28, 32, 38))
            d.text(c, s, x + 50f, 37f, 13.5f, if (tab == i) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
        }
    }

    fun draw(c: Canvas) = current.draw(c)
    fun mapAt(x: Float, y: Float) = current.mapAt(x, y)
    fun back() = current.back()

    private var onTabs = false
    fun touch(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) onTabs = y < 56f
        if (!onTabs) { current.touch(action, x, y); return }
        if (action == MotionEvent.ACTION_UP && y < 56f && x >= 84f && x < 500f) select(((x - 84f) / 104f).toInt().coerceIn(0, 3))
    }
}
