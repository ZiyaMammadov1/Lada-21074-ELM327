package az.vazpanel

/** Activity-nin ekranlara verdiyi isler. Trip bolmesinin her hissesi yalniz oz interfeysini gorur. */
interface TripHost : TripsHost, PlacesHost, RoadsHost, ParkHost, AnalysisHost {
    fun loadHealth()
    fun calibrate()
    val book: ServiceBook
    fun odoDialog()
    fun serviceDone(id: String)
    fun serviceEdit(id: String?)
    fun editFanTemp()
}
