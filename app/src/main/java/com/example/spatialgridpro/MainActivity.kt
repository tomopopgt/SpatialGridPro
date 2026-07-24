package com.example.spatialgridpro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.random.Random

// =================================================================
// 1. Geometry & Spatial Data Structures
// =================================================================

data class Point2D(
    val id: String = UUID.randomUUID().toString(),
    val x: Float,
    val y: Float,
    val label: String
)

data class BoundingBox(
    val minX: Float, val minY: Float, val maxX: Float, val maxY: Float
) {
    fun contains(p: Point2D): Boolean = p.x in minX..maxX && p.y in minY..maxY

    fun intersects(other: BoundingBox): Boolean =
        !(other.minX > maxX || other.maxX < minX || other.minY > maxY || other.maxY < minY)
}

sealed interface QuadTreeNode {
    val bounds: BoundingBox

    data class Leaf(
        override val bounds: BoundingBox,
        val points: List<Point2D>
    ) : QuadTreeNode

    data class Branch(
        override val bounds: BoundingBox,
        val northWest: QuadTreeNode,
        val northEast: QuadTreeNode,
        val southWest: QuadTreeNode,
        val southEast: QuadTreeNode
    ) : QuadTreeNode
}

// =================================================================
// 2. QuadTree Algorithm Engine
// =================================================================

class QuadTreeEngine(private val maxCapacityPerLeaf: Int = 3) {

    fun buildTree(bounds: BoundingBox, points: List<Point2D>): QuadTreeNode {
        var root: QuadTreeNode = QuadTreeNode.Leaf(bounds, emptyList())
        for (p in points) {
            root = insert(root, p)
        }
        return root
    }

    private fun insert(node: QuadTreeNode, point: Point2D): QuadTreeNode {
        if (!node.bounds.contains(point)) return node

        return when (node) {
            is QuadTreeNode.Leaf -> {
                if (node.points.size < maxCapacityPerLeaf) {
                    node.copy(points = node.points + point)
                } else {
                    val branch = subdivide(node.bounds)
                    insertAll(branch, node.points + point)
                }
            }
            is QuadTreeNode.Branch -> {
                node.copy(
                    northWest = insert(node.northWest, point),
                    northEast = insert(node.northEast, point),
                    southWest = insert(node.southWest, point),
                    southEast = insert(node.southEast, point)
                )
            }
        }
    }

    private fun insertAll(node: QuadTreeNode, points: List<Point2D>): QuadTreeNode {
        var current = node
        for (p in points) {
            current = insert(current, p)
        }
        return current
    }

    private fun subdivide(bounds: BoundingBox): QuadTreeNode.Branch {
        val midX = (bounds.minX + bounds.maxX) / 2f
        val midY = (bounds.minY + bounds.maxY) / 2f

        return QuadTreeNode.Branch(
            bounds = bounds,
            northWest = QuadTreeNode.Leaf(BoundingBox(bounds.minX, bounds.minY, midX, midY), emptyList()),
            northEast = QuadTreeNode.Leaf(BoundingBox(midX, bounds.minY, bounds.maxX, midY), emptyList()),
            southWest = QuadTreeNode.Leaf(BoundingBox(bounds.minX, midY, midX, bounds.maxY), emptyList()),
            southEast = QuadTreeNode.Leaf(BoundingBox(midX, midY, bounds.maxX, bounds.maxY), emptyList())
        )
    }

    fun queryRange(node: QuadTreeNode, range: BoundingBox): List<Point2D> {
        val results = mutableListOf<Point2D>()
        fun search(curr: QuadTreeNode) {
            if (!curr.bounds.intersects(range)) return

            when (curr) {
                is QuadTreeNode.Leaf -> {
                    for (p in curr.points) {
                        if (range.contains(p)) results.add(p)
                    }
                }
                is QuadTreeNode.Branch -> {
                    search(curr.northWest)
                    search(curr.northEast)
                    search(curr.southWest)
                    search(curr.southEast)
                }
            }
        }
        search(node)
        return results
    }
}

// =================================================================
// 3. State & Controller
// =================================================================

data class SpatialSearchResult(
    val rootNode: QuadTreeNode,
    val allPointsCount: Int,
    val searchRegion: BoundingBox,
    val matchedPoints: List<Point2D>
)

sealed interface SpatialUiState {
    object Idle : SpatialUiState
    object Processing : SpatialUiState
    data class Success(val result: SpatialSearchResult) : SpatialUiState
    data class Error(val message: String) : SpatialUiState
}

class SpatialGridController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engine = QuadTreeEngine(maxCapacityPerLeaf = 3)

    private val _uiState = MutableStateFlow<SpatialUiState>(SpatialUiState.Idle)
    val uiState: StateFlow<SpatialUiState> = _uiState.asStateFlow()

    private val pointList = mutableListOf<Point2D>()
    private val worldBounds = BoundingBox(0f, 0f, 1f, 1f)

    init {
        generateRandomPoints(15)
    }

    fun generateRandomPoints(count: Int) {
        scope.launch {
            _uiState.value = SpatialUiState.Processing

            val result = withContext(Dispatchers.Default) {
                runCatching {
                    pointList.clear()
                    repeat(count) { i ->
                        pointList.add(
                            Point2D(
                                x = Random.nextFloat() * 0.9f + 0.05f,
                                y = Random.nextFloat() * 0.9f + 0.05f,
                                label = "Asset-#${i + 1}"
                            )
                        )
                    }
                    executeSpatialQuery(BoundingBox(0.3f, 0.3f, 0.7f, 0.7f))
                }
            }

            delay(300)

            // 💡 修正箇所: onSuccess で SpatialUiState.Success で包む
            _uiState.value = result.fold(
                onSuccess = { SpatialUiState.Success(it) },
                onFailure = { SpatialUiState.Error(it.message ?: "計算エラー") }
            )
        }
    }

    fun updateSearchRegion(searchRange: BoundingBox) {
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    executeSpatialQuery(searchRange)
                }
            }
            // 💡 修正箇所: onSuccess で SpatialUiState.Success で包む
            _uiState.value = result.fold(
                onSuccess = { SpatialUiState.Success(it) },
                onFailure = { SpatialUiState.Error(it.message ?: "計算エラー") }
            )
        }
    }

    private fun executeSpatialQuery(range: BoundingBox): SpatialSearchResult {
        val tree = engine.buildTree(worldBounds, pointList)
        val matched = engine.queryRange(tree, range)
        return SpatialSearchResult(
            rootNode = tree,
            allPointsCount = pointList.size,
            searchRegion = range,
            matchedPoints = matched
        )
    }
}

// =================================================================
// 4. UI Layer (Compose & QuadTree Canvas Renderer)
// =================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SpatialGridScreen()
            }
        }
    }
}

@Composable
fun SpatialGridScreen() {
    val controller = remember { SpatialGridController() }
    val uiState by controller.uiState.collectAsState()

    var rangeSize by remember { mutableStateOf(0.4f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F172A))
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("🌐 SpatialGrid Pro", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                // 💡 修正箇所: $ 記号を除去し普通テキストに
                Text("四分木（QuadTree）空間分割 ＆ O(log N) 高速2Dインデックス検索", color = Color(0xFF94A3B8), fontSize = 11.sp)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("⚙️ 空間検索コントロール", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Button(
                        onClick = { controller.generateRandomPoints(15) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("🎲 アセット15個を再配置", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { controller.generateRandomPoints(30) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0D9488)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("⚡ 高密度 (30個) 配置", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text("🔍 検索範囲サイズの調整: ${(rangeSize * 100).toInt()}%", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                Slider(
                    value = rangeSize,
                    onValueChange = {
                        rangeSize = it
                        val min = 0.5f - (it / 2f)
                        val max = 0.5f + (it / 2f)
                        controller.updateSearchRegion(BoundingBox(min, min, max, max))
                    },
                    valueRange = 0.1f..0.8f,
                    colors = SliderDefaults.colors(thumbColor = Color(0xFF38BDF8), activeTrackColor = Color(0xFF0284C7))
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().height(320.dp).padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF020617)),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155))
        ) {
            val activeResult = (uiState as? SpatialUiState.Success)?.result

            if (activeResult != null) {
                QuadTreeCanvas(
                    spatialResult = activeResult,
                    modifier = Modifier.fillMaxSize().padding(12.dp)
                )
            }
        }

        AnimatedContent(targetState = uiState, label = "SpatialState") { state ->
            when (state) {
                is SpatialUiState.Idle -> Text("初期化中...", color = Color.Gray)
                is SpatialUiState.Processing -> Text("空間インデックス作成中...", color = Color.Gray)
                is SpatialUiState.Error -> Text("エラー: ${state.message}", color = Color.Red)
                is SpatialUiState.Success -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF065F46))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("🎯 範囲内検出アセット", color = Color.White, fontWeight = FontWeight.Bold)
                                Text("${state.result.matchedPoints.size} / ${state.result.allPointsCount} 件", color = Color(0xFFA7F3D0), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "検出対象: " + if (state.result.matchedPoints.isEmpty()) "なし" else state.result.matchedPoints.joinToString(", ") { it.label },
                                color = Color(0xFFE0F2FE),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QuadTreeCanvas(spatialResult: SpatialSearchResult, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        fun drawNodeBounds(node: QuadTreeNode) {
            val b = node.bounds
            val rectTopLeft = Offset(b.minX * w, b.minY * h)
            val rectSize = Size((b.maxX - b.minX) * w, (b.maxY - b.minY) * h)

            drawRect(
                color = Color(0xFF334155),
                topLeft = rectTopLeft,
                size = rectSize,
                style = Stroke(width = 1.dp.toPx())
            )

            when (node) {
                is QuadTreeNode.Leaf -> {
                    node.points.forEach { p ->
                        val isMatched = spatialResult.matchedPoints.contains(p)
                        drawCircle(
                            color = if (isMatched) Color(0xFF34D399) else Color(0xFF38BDF8),
                            radius = if (isMatched) 7.dp.toPx() else 4.dp.toPx(),
                            center = Offset(p.x * w, p.y * h)
                        )
                    }
                }
                is QuadTreeNode.Branch -> {
                    drawNodeBounds(node.northWest)
                    drawNodeBounds(node.northEast)
                    drawNodeBounds(node.southWest)
                    drawNodeBounds(node.southEast)
                }
            }
        }

        drawNodeBounds(spatialResult.rootNode)

        val sr = spatialResult.searchRegion
        val searchTopLeft = Offset(sr.minX * w, sr.minY * h)
        val searchSize = Size((sr.maxX - sr.minX) * w, (sr.maxY - sr.minY) * h)

        drawRect(
            color = Color(0xFFFDE047),
            topLeft = searchTopLeft,
            size = searchSize,
            style = Stroke(width = 2.dp.toPx())
        )
    }
}