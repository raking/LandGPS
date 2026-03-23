package com.example.landgps

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.naver.maps.geometry.LatLng
import com.naver.maps.map.*
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.PolygonOverlay
import com.naver.maps.map.util.FusedLocationSource
import java.io.*
import kotlin.math.*
import android.widget.EditText
import org.json.JSONObject
import java.net.HttpURLConnection
import com.example.landgps.network.BluetoothGnssManager
import com.example.landgps.network.NtripClient
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.appcompat.app.AlertDialog

class MainActivity :
    AppCompatActivity(), OnMapReadyCallback {
    private lateinit var locationSource: FusedLocationSource
    private var naverMap: NaverMap? = null
    
    private val coordinates = mutableListOf<LatLng>()
    private val markers = mutableListOf<Marker>()
    private var polygonOverlay: PolygonOverlay? = null

    // RTK Integration
    private lateinit var ntripClient: NtripClient
    private val btManager = BluetoothGnssManager()

    companion object {
        private const val LOCATION_PERMISSION_REQUEST_CODE = 1000
        private val PERMISSIONS = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        
        // 지오코딩 API 호출을 위한 인증 정보 (실제 발급받은 값을 입력하세요)
        private const val NAVER_CLIENT_ID = "6ifgyfxw64"
        private const val NAVER_CLIENT_SECRET = "6iRFaVgDtM0xHFtYAYyu26rEvYxoovHtP3aF3w6b"
        
        // 브이월드 API 키 (필지정보 조회용)
        private const val VWORLD_API_KEY = "5E75277A-0120-351E-A372-31D0E94E9FBD"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // 0. 네이버 지도 SDK 수동 설정 (매니페스트 설정이 안 될 경우를 대비)
        NaverMapSdk.getInstance(this).client = NaverMapSdk.NaverCloudPlatformClient(NAVER_CLIENT_ID)
        
        // 인증 실패 리스너 (401 에러 원인 분석용)
        NaverMapSdk.getInstance(this).onAuthFailedListener = 
            NaverMapSdk.OnAuthFailedListener { exception ->
                runOnUiThread {
                    val actualPackageName = packageName
                    val msg = when {
                        exception.message?.contains("401") == true -> 
                            "401 에러: 콘솔의 패키지명($actualPackageName)과 SHA-1이 일치하는지 확인하세요."
                        else -> "인증 실패: ${exception.message}"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }

        setContentView(R.layout.activity_main)

        // 1. 위치 소스 초기화
        locationSource = FusedLocationSource(this, LOCATION_PERMISSION_REQUEST_CODE)

        // 2. 지도 프래그먼트 설정
        val mapFragment = supportFragmentManager.findFragmentById(R.id.map) as MapFragment
        mapFragment.getMapAsync(this)

        // 3. 버튼 리스너 설정
        initButtons()
    }

    override fun onMapReady(map: NaverMap) {
        this.naverMap = map
        
        // 1. 현위치 표시 (빨간색 점 커스텀 및 실시간 추적)
        val locationOverlay = map.locationOverlay
        locationOverlay.isVisible = true
        // 빨간색 점으로 표시하기 위해 시스템 아이콘(busy: 빨간색)을 활용하거나 
        // 투명도 없는 circleColor를 사용하여 빨간 점 효과를 줍니다.
        locationOverlay.icon = com.naver.maps.map.overlay.OverlayImage.fromResource(android.R.drawable.presence_busy)
        locationOverlay.circleColor = android.graphics.Color.argb(30, 255, 0, 0) // 주변에 옅은 빨간 원
        locationOverlay.circleRadius = 100
        
        // 현위치 말풍선 추가 (빨간색)
        val infoWindow = com.naver.maps.map.overlay.InfoWindow()
        infoWindow.adapter = object : com.naver.maps.map.overlay.InfoWindow.DefaultViewAdapter(this) {
            override fun getView(infoWindow: com.naver.maps.map.overlay.InfoWindow): android.view.View {
                val tv = android.widget.TextView(this@MainActivity)
                tv.text = "현재 위치"
                tv.setTextColor(android.graphics.Color.WHITE)
                tv.setPadding(20, 10, 20, 10)
                
                val shape = android.graphics.drawable.GradientDrawable()
                shape.setColor(android.graphics.Color.RED)
                shape.cornerRadius = 15f
                tv.background = shape
                
                return tv
            }
        }
        infoWindow.open(locationOverlay)
        
        // 현위치 클릭 시 GPS 정보 표시
        locationOverlay.setOnClickListener {
            val pos = locationOverlay.position
            Toast.makeText(this, "현위치 GPS:\n위도: ${pos.latitude}\n경도: ${pos.longitude}", Toast.LENGTH_SHORT).show()
            true
        }
        
        // 2. 지적도(토지 경계선) 레이어 활성화
        map.setLayerGroupEnabled(NaverMap.LAYER_GROUP_CADASTRAL, true)
        
        // 런타임 권한 확인 후 현위치 활성화
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, PERMISSIONS, LOCATION_PERMISSION_REQUEST_CODE)
        } else {
            enableLocation(map)
        }

    }

    private fun enableLocation(map: NaverMap) {
        map.locationSource = locationSource
        map.locationTrackingMode = LocationTrackingMode.Follow // 실시간 위치 추적 모드
        map.uiSettings.isLocationButtonEnabled = true
    }

    private fun addMarker(latLng: LatLng) {
        coordinates.add(latLng)
        val marker = Marker().apply {
            position = latLng
            iconTintColor = android.graphics.Color.BLUE // 3. 교차점(꼭짓점) 파란색 표시
            this.map = naverMap
            
            // 4. 클릭 시 GPS 정보 확인
            setOnClickListener {
                Toast.makeText(this@MainActivity, 
                    "GPS 정보\n위도: ${latLng.latitude}\n경도: ${latLng.longitude}", 
                    Toast.LENGTH_SHORT).show()
                true
            }
        }
        markers.add(marker)
    }

    private fun initButtons() {
        findViewById<Button>(R.id.btnSearch).setOnClickListener {
            val address = findViewById<EditText>(R.id.etAddress).text.toString().trim()
            if (address.isNotEmpty()) {
                searchAddress(address)
            } else {
                Toast.makeText(this, "주소를 입력해주세요.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnMapType).setOnClickListener {
            naverMap?.let { map ->
                if (map.mapType == NaverMap.MapType.Basic) {
                    map.mapType = NaverMap.MapType.Satellite
                    (it as Button).text = "일반지도"
                } else {
                    map.mapType = NaverMap.MapType.Basic
                    (it as Button).text = "위성지도"
                }
            }
        }

        findViewById<Button>(R.id.btnExport).setOnClickListener {
            if (coordinates.isEmpty()) {
                Toast.makeText(this, "저장할 좌표가 없습니다.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            exportToCSV()
        }

        findViewById<Button>(R.id.btnImport).setOnClickListener {
            importFromCSV()
        }

        findViewById<Button>(R.id.btnDrawPolygon).setOnClickListener {
            drawPolygon()
        }

        findViewById<Button>(R.id.btnCalcArea).setOnClickListener {
            if (coordinates.size < 3) {
                Toast.makeText(this, "면적 계산을 위해 최소 3개의 점이 필요합니다.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val area = calculateArea(coordinates)
            Toast.makeText(this, "계산된 면적: %.2f m²".format(area), Toast.LENGTH_LONG).show()
        }

        findViewById<Button>(R.id.btnClear).setOnClickListener {
            clearAll()
        }

        findViewById<Button>(R.id.btnRtk).setOnClickListener {
            showRtkDialog()
        }
    }

    private fun showRtkDialog() {
        // Bluetooth Device List
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = bluetoothManager.adapter
        
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Bluetooth를 켜주세요.", Toast.LENGTH_SHORT).show()
            return
        }

        val pairedDevices = adapter.bondedDevices.toList()
        val deviceNames = pairedDevices.map { it.name ?: it.address }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("RTK 연결 (NGII NTRIP)")
            .setItems(deviceNames) { _, which ->
                val selectedDevice = pairedDevices[which]
                startRtkFlow(selectedDevice)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun startRtkFlow(device: BluetoothDevice) {
        // 1. Initialize NtripClient with default NGII settings (Replace with your actual ID/PW)
        ntripClient = NtripClient(
            host = "RTS1.ngii.go.kr",
            port = 2101,
            mountPoint = "VRS-RTCM31",
            user = "YOUR_ID", // TODO: Move to Settings or secure storage
            pass = "ngii"
        )

        // 2. Setup RTCM Data Flow: Ntrip -> Bluetooth Receiver
        ntripClient.rtcmCallback = { data ->
            btManager.sendRtcm(data)
        }
        
        ntripClient.statusCallback = { msg ->
            runOnUiThread { Toast.makeText(this, "[NTRIP] $msg", Toast.LENGTH_SHORT).show() }
        }

        // 3. Setup NMEA Data Flow: Bluetooth Receiver -> Map
        btManager.statusCallback = { msg ->
            runOnUiThread { Toast.makeText(this, "[Bluetooth] $msg", Toast.LENGTH_SHORT).show() }
        }

        btManager.nmeaCallback = { nmea ->
            // Parse NMEA for precision tracking (Simple logic for demonstration)
            if (nmea.startsWith("$GPGGA") || nmea.startsWith("$GNGGA")) {
                parseNmeaLocation(nmea)
            }
        }

        // Start both
        btManager.connect(device)
        ntripClient.start()
    }

    private fun parseNmeaLocation(nmea: String) {
        // NMEA parsing logic would go here to update the map with high precision.
        // For now, we'll log it. In a real app, use a custom LocationSource.
        android.util.Log.d("RTK_NMEA", nmea)
    }


    private fun searchAddress(address: String) {
        if (NAVER_CLIENT_SECRET == "YOUR_NAVER_MAP_CLIENT_SECRET") {
            Toast.makeText(this, "기능을 사용하려면 MainActivity.kt에 Client Secret을 입력해주세요.", Toast.LENGTH_LONG).show()
            return
        }

        Thread {
            try {
                val encodedAddress = URLEncoder.encode(address, "UTF-8")
                val urlString = "https://maps.apigw.ntruss.com/map-geocode/v2/geocode?query=$encodedAddress"
                val url = URL(urlString)
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.setRequestProperty("X-NCP-APIGW-API-KEY-ID", NAVER_CLIENT_ID)
                connection.setRequestProperty("X-NCP-APIGW-API-KEY", NAVER_CLIENT_SECRET)

                val responseCode = connection.responseCode
                if (responseCode == 200) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val jsonObject = JSONObject(response)
                    val addresses = jsonObject.getJSONArray("addresses")
                    
                    if (addresses.length() > 0) {
                        val firstAddress = addresses.getJSONObject(0)
                        // x는 경도(lng), y는 위도(lat)
                        val lat = firstAddress.getString("y").toDouble()
                        val lng = firstAddress.getString("x").toDouble()
                        
                        runOnUiThread {
                            val targetLatLng = LatLng(lat, lng)
                            val cameraUpdate = CameraUpdate.scrollTo(targetLatLng)
                                .animate(CameraAnimation.Easing)
                            naverMap?.moveCamera(cameraUpdate)
                            
                            // 검색한 위치에 마커 꽂기
                            val searchMarker = Marker().apply {
                                position = targetLatLng
                                iconTintColor = android.graphics.Color.RED // 빨간색 마커
                                map = naverMap
                            }
                            markers.add(searchMarker)
                            Toast.makeText(this, "지도 이동 완료", Toast.LENGTH_SHORT).show()
                            
                            // 브이월드 공공데이터(필지정보) 연동 시작
                            fetchVWorldParcelData(address)
                        }
                    } else {
                        runOnUiThread { Toast.makeText(this, "주소 검색 결과가 없습니다.", Toast.LENGTH_SHORT).show() }
                    }
                } else {
                    runOnUiThread { Toast.makeText(this, "검색 실패: HTTP $responseCode", Toast.LENGTH_SHORT).show() }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread { 
                    Toast.makeText(this, "주소 검색 오류: ${e.message ?: e.toString()}", Toast.LENGTH_LONG).show() 
                }
            }
        }.start()
    }

    private fun fetchVWorldParcelData(address: String) {
        if (VWORLD_API_KEY == "YOUR_VWORLD_API_KEY") return

        Thread {
            try {
                val encodedAddress = URLEncoder.encode(address, "UTF-8")
                // 1. PNU 코드 조회를 위한 검색 API 호출
                val searchUrl = "https://api.vworld.kr/req/search?service=search&request=search&type=address&category=parcel&query=$encodedAddress&key=$VWORLD_API_KEY"
                val connection = URL(searchUrl).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"

                if (connection.responseCode == 200) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(response)
                    val items = json.getJSONObject("response").optJSONObject("result")?.optJSONArray("items")
                    
                    if (items != null && items.length() > 0) {
                        val pnu = items.getJSONObject(0).optString("id") // PNU 코드
                        
                        // 2. 받은 PNU로 지적 정보(지목, 면적, 형상) 조회 (데이터 API)
                        // geometry 정보를 함께 가져오기 위해 기본 API 호출을 유지합니다.
                        val dataUrl = "https://api.vworld.kr/req/data?service=data&request=GetFeature&data=LP_PA_CBND_BUBUN&attrFilter=pnu:like:$pnu&key=$VWORLD_API_KEY"
                        val dataConn = URL(dataUrl).openConnection() as HttpURLConnection
                        if (dataConn.responseCode == 200) {
                            val dataRes = dataConn.inputStream.bufferedReader().use { it.readText() }
                            val dataJson = JSONObject(dataRes)
                            val featureObject = dataJson.optJSONObject("response")?.optJSONObject("result")
                                          ?.optJSONObject("featureCollection")?.optJSONArray("features")
                                          ?.optJSONObject(0)
                            
                            val properties = featureObject?.optJSONObject("properties")
                            val geometry = featureObject?.optJSONObject("geometry")
                            
                            if (properties != null) {
                                // VWORLD LP_PA_CBND_BUBUN 레이어의 실제 필드명 대응
                                val jimok = properties.optString("lndcl_nm", properties.optString("jimok_nm", "미확인"))
                                val parea = properties.optString("ar", properties.optString("parea", "0"))
                                val jibun = properties.optString("jibun", "")
                                
                                runOnUiThread {
                                    Toast.makeText(this, 
                                        "[공공데이터 필지정보]\n지번: $jibun\n지목: $jimok\n공식면적: ${parea}m²", 
                                        Toast.LENGTH_LONG).show()
                                }
                            }

                            // GPS 경계점(Geometry) 목록 가져와서 그리기
                            if (geometry != null) {
                                val type = geometry.optString("type")
                                val boundaryCoords = mutableListOf<LatLng>()
                                
                                try {
                                    if (type == "Polygon") {
                                        val rings = geometry.getJSONArray("coordinates")
                                        if (rings.length() > 0) {
                                            val outerRing = rings.getJSONArray(0)
                                            for (i in 0 until outerRing.length()) {
                                                val coord = outerRing.getJSONArray(i)
                                                // VWORLD는 Lon, Lat 순서 (EPSG:4326 기준)
                                                boundaryCoords.add(LatLng(coord.getDouble(1), coord.getDouble(0)))
                                            }
                                        }
                                    } else if (type == "MultiPolygon") {
                                        val polygons = geometry.getJSONArray("coordinates")
                                        if (polygons.length() > 0) {
                                            val firstPolygon = polygons.getJSONArray(0)
                                            val outerRing = firstPolygon.getJSONArray(0)
                                            for (i in 0 until outerRing.length()) {
                                                val coord = outerRing.getJSONArray(i)
                                                boundaryCoords.add(LatLng(coord.getDouble(1), coord.getDouble(0)))
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }

                                if (boundaryCoords.isNotEmpty()) {
                                    runOnUiThread {
                                        // 기존 데이터를 초기화하고 지적도 경계선으로 채움
                                        clearAll()
                                        coordinates.addAll(boundaryCoords)
                                        drawPolygon()
                                        
                                        // 경계선 꼭짓점에 마커도 추가
                                        for (latLng in boundaryCoords) {
                                            addMarker(latLng)
                                        }

                                        Toast.makeText(this, "지적도 경계점 ${boundaryCoords.size}개를 성공적으로 그렸습니다.", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    runOnUiThread { Toast.makeText(this, "경계 좌표를 추출하지 못했습니다 (Type: $type)", Toast.LENGTH_SHORT).show() }
                                }
                            } else {
                                runOnUiThread { Toast.makeText(this, "경계 데이터(Geometry)가 응답에 없습니다.", Toast.LENGTH_SHORT).show() }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    Toast.makeText(this, "필지정보 조회 오류: ${e.message ?: e.toString()}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun drawPolygon() {
        if (coordinates.size < 3) {
            Toast.makeText(this, "다각형을 그리려면 3개 이상의 좌표가 필요합니다.", Toast.LENGTH_SHORT).show()
            return
        }
        polygonOverlay?.map = null // 기존 다각형 제거
        polygonOverlay = PolygonOverlay().apply {
            coords = coordinates
            color = 0x5000FF00 // 5. 녹색 반투명 채우기 (0xAARRGGBB)
            outlineColor = android.graphics.Color.GREEN // 녹색 테두리
            outlineWidth = 5
            map = naverMap
        }
    }

    private fun clearAll() {
        coordinates.clear()
        markers.forEach { it.map = null }
        markers.clear()
        polygonOverlay?.map = null
        polygonOverlay = null
        Toast.makeText(this, "데이터가 초기화되었습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun exportToCSV() {
        try {
            val file = File(getExternalFilesDir(null), "land_data.csv")
            // Kotlin의 use { ... } 활용: 자동으로 리소스를 닫아주어 메모리 누수 방지
            file.bufferedWriter().use { writer ->
                writer.write("Latitude,Longitude\n")
                coordinates.forEach { writer.write("${it.latitude},${it.longitude}\n") }
            }
            Toast.makeText(this, "저장 완료: ${file.absolutePath}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "저장 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importFromCSV() {
        val file = File(getExternalFilesDir(null), "land_data.csv")
        if (!file.exists()) {
            Toast.makeText(this, "저장된 파일이 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        
        try {
            clearAll()
            // file.useLines를 쓰면 버퍼 리더 생성, 열기, 닫기, 예외처리가 모두 자동 진행됨
            file.useLines { lines ->
                // 첫 줄(Header) 건너뛰기
                lines.drop(1).forEach { line ->
                    val parts = line.split(",")
                    if (parts.size == 2) {
                        addMarker(LatLng(parts[0].toDouble(), parts[1].toDouble()))
                    }
                }
            }
            drawPolygon()
            Toast.makeText(this, "데이터를 불러왔습니다.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "불러오기 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // 면적 계산 (좌표 기반 다각형 면적)
    // Tip: 아래 수식은 지구 표면의 곡률을 단순 추정한 방식입니다. 
    // 더욱 전문적이고 정밀한 구역의 면적 계산이 필요한 앱에서는 구글 Maps의 SphericalUtil.computeArea() 등 
    // 구면 기하학 전용 유틸리티 적용을 권장합니다.
    private fun calculateArea(coords: List<LatLng>): Double {
        val earthRadius = 6371000.0 // meters
        var area = 0.0
        if (coords.size > 2) {
            for (i in coords.indices) {
                val p1 = coords[i]
                val p2 = coords[(i + 1) % coords.size]
                area += Math.toRadians(p2.longitude - p1.longitude) *
                        (2 + sin(Math.toRadians(p1.latitude)) + sin(Math.toRadians(p2.latitude)))
            }
            area = abs(area * earthRadius * earthRadius / 2.0)
        }
        return area
    }

    // 주의 사항: 화면 회전 시 (Configuration Change) Activity가 재시작되어 coordinates / markers 데이터가 날아갈 수 있습니다.
    // 상용화 목적의 개발 시에는 ViewModel과 onSaveInstanceState를 도입하여 데이터 유지를 위한 라이프사이클 관리가 필요합니다.

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (locationSource.onRequestPermissionsResult(requestCode, permissions, grantResults)) {
            if (!locationSource.isActivated) { // 권한 거부됨
                naverMap?.locationTrackingMode = LocationTrackingMode.None
            } else {
                naverMap?.let { enableLocation(it) }
            }
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }
}