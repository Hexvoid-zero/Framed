package app.framed.camera.coaching

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

enum class PoseCategory(val label: String) {
    PORTRAIT("Portrait"),
    STANDING("Standing"),
    SEATED("Seated"),
    SELFIE("Selfie & Mirror"),
    COUPLES("Couples"),
    EDITORIAL("Editorial"),
}

/**
 * Declarative normalized 0..1 contour path definition so every pose overlay is
 * 100% original artwork, resolution-independent, and mirrors cleanly for selfie mode.
 */
data class PoseGuide(
    val id: String,
    val name: String,
    val category: PoseCategory,
    val tip: String,
    val heads: List<PoseCircle>,
    val strokes: List<List<Pair<Float, Float>>>,
)

data class PoseCircle(
    val cx: Float,
    val cy: Float,
    val radius: Float,
)

object PoseGuideCatalog {

    val poses: List<PoseGuide> = listOf(
        // ── PORTRAIT ──
        PoseGuide(
            id = "p_classic_headshot",
            name = "Classic Portrait",
            category = PoseCategory.PORTRAIT,
            tip = "Angle shoulders 30° and align eyes on upper third",
            heads = listOf(PoseCircle(0.50f, 0.31f, 0.115f)),
            strokes = listOf(
                listOf(0.45f to 0.42f, 0.44f to 0.48f, 0.25f to 0.56f, 0.20f to 0.85f),
                listOf(0.55f to 0.42f, 0.56f to 0.48f, 0.76f to 0.54f, 0.80f to 0.85f),
                listOf(0.38f to 0.52f, 0.50f to 0.58f, 0.63f to 0.52f),
            ),
        ),
        PoseGuide(
            id = "p_over_shoulder",
            name = "Over Shoulder",
            category = PoseCategory.PORTRAIT,
            tip = "Turn torso sideways and glance back toward lens",
            heads = listOf(PoseCircle(0.46f, 0.30f, 0.11f)),
            strokes = listOf(
                listOf(0.42f to 0.41f, 0.46f to 0.49f, 0.65f to 0.54f, 0.72f to 0.86f),
                listOf(0.46f to 0.49f, 0.28f to 0.55f, 0.25f to 0.74f, 0.34f to 0.88f),
                listOf(0.55f to 0.52f, 0.48f to 0.70f, 0.46f to 0.88f),
            ),
        ),
        PoseGuide(
            id = "p_chin_rest",
            name = "Chin Rest",
            category = PoseCategory.PORTRAIT,
            tip = "Rest chin gently on fingertips to soften jawline",
            heads = listOf(PoseCircle(0.52f, 0.32f, 0.115f)),
            strokes = listOf(
                listOf(0.24f to 0.86f, 0.28f to 0.56f, 0.44f to 0.48f),
                listOf(0.78f to 0.86f, 0.72f to 0.56f, 0.58f to 0.48f),
                listOf(0.36f to 0.84f, 0.42f to 0.60f, 0.47f to 0.44f, 0.52f to 0.43f),
            ),
        ),
        PoseGuide(
            id = "p_side_profile",
            name = "Side Profile",
            category = PoseCategory.PORTRAIT,
            tip = "Align profile silhouette against clean negative space",
            heads = listOf(PoseCircle(0.38f, 0.33f, 0.11f)),
            strokes = listOf(
                listOf(0.48f to 0.30f, 0.52f to 0.34f, 0.49f to 0.38f, 0.46f to 0.43f),
                listOf(0.34f to 0.43f, 0.30f to 0.54f, 0.26f to 0.86f),
                listOf(0.45f to 0.44f, 0.54f to 0.54f, 0.52f to 0.86f),
            ),
        ),
        PoseGuide(
            id = "p_sun_tilt",
            name = "Sunlit Tilt",
            category = PoseCategory.PORTRAIT,
            tip = "Tilt chin slightly upward toward golden directional light",
            heads = listOf(PoseCircle(0.55f, 0.30f, 0.11f)),
            strokes = listOf(
                listOf(0.48f to 0.40f, 0.44f to 0.49f, 0.24f to 0.58f, 0.22f to 0.86f),
                listOf(0.58f to 0.40f, 0.62f to 0.49f, 0.78f to 0.56f, 0.80f to 0.86f),
                listOf(0.32f to 0.68f, 0.44f to 0.58f, 0.50f to 0.50f),
            ),
        ),
        PoseGuide(
            id = "p_hands_hair",
            name = "Hair Tuck",
            category = PoseCategory.PORTRAIT,
            tip = "Raise one hand to tuck hair for natural triangular framing",
            heads = listOf(PoseCircle(0.48f, 0.32f, 0.11f)),
            strokes = listOf(
                listOf(0.42f to 0.43f, 0.26f to 0.55f, 0.22f to 0.86f),
                listOf(0.55f to 0.43f, 0.74f to 0.52f, 0.80f to 0.38f, 0.60f to 0.28f),
                listOf(0.68f to 0.56f, 0.70f to 0.86f),
            ),
        ),

        // ── STANDING ──
        PoseGuide(
            id = "s_contrapposto",
            name = "Contrapposto",
            category = PoseCategory.STANDING,
            tip = "Shift weight onto back hip and relax front knee",
            heads = listOf(PoseCircle(0.50f, 0.18f, 0.065f)),
            strokes = listOf(
                listOf(0.38f to 0.30f, 0.50f to 0.27f, 0.62f to 0.31f),
                listOf(0.40f to 0.30f, 0.42f to 0.50f, 0.38f to 0.58f, 0.41f to 0.88f),
                listOf(0.60f to 0.31f, 0.57f to 0.50f, 0.61f to 0.58f, 0.56f to 0.88f),
                listOf(0.38f to 0.30f, 0.33f to 0.46f, 0.39f to 0.55f),
                listOf(0.62f to 0.31f, 0.66f to 0.47f, 0.63f to 0.60f),
            ),
        ),
        PoseGuide(
            id = "s_walking_stride",
            name = "Walking Candid",
            category = PoseCategory.STANDING,
            tip = "Take a slow step forward mid-stride toward the lens",
            heads = listOf(PoseCircle(0.49f, 0.17f, 0.062f)),
            strokes = listOf(
                listOf(0.38f to 0.29f, 0.50f to 0.26f, 0.61f to 0.29f),
                listOf(0.40f to 0.29f, 0.43f to 0.52f, 0.35f to 0.72f, 0.32f to 0.89f),
                listOf(0.59f to 0.29f, 0.56f to 0.52f, 0.63f to 0.70f, 0.67f to 0.87f),
                listOf(0.38f to 0.29f, 0.32f to 0.45f, 0.36f to 0.57f),
                listOf(0.61f to 0.29f, 0.68f to 0.44f, 0.64f to 0.55f),
            ),
        ),
        PoseGuide(
            id = "s_wall_lean",
            name = "Wall Lean",
            category = PoseCategory.STANDING,
            tip = "Rest one shoulder on a wall and cross outer ankle",
            heads = listOf(PoseCircle(0.60f, 0.19f, 0.063f)),
            strokes = listOf(
                listOf(0.76f to 0.10f, 0.76f to 0.90f), // Wall vertical reference
                listOf(0.50f to 0.30f, 0.61f to 0.27f, 0.71f to 0.30f),
                listOf(0.52f to 0.30f, 0.55f to 0.54f, 0.46f to 0.72f, 0.55f to 0.87f),
                listOf(0.69f to 0.30f, 0.66f to 0.54f, 0.64f to 0.88f),
                listOf(0.50f to 0.30f, 0.45f to 0.46f, 0.53f to 0.54f),
            ),
        ),
        PoseGuide(
            id = "s_pockets_cool",
            name = "Hands in Pockets",
            category = PoseCategory.STANDING,
            tip = "Tuck thumbs in pockets to create relaxed elbow triangles",
            heads = listOf(PoseCircle(0.50f, 0.18f, 0.065f)),
            strokes = listOf(
                listOf(0.37f to 0.30f, 0.50f to 0.27f, 0.63f to 0.30f),
                listOf(0.37f to 0.30f, 0.31f to 0.44f, 0.42f to 0.54f),
                listOf(0.63f to 0.30f, 0.69f to 0.44f, 0.58f to 0.54f),
                listOf(0.41f to 0.30f, 0.42f to 0.54f, 0.40f to 0.88f),
                listOf(0.59f to 0.30f, 0.58f to 0.54f, 0.60f to 0.88f),
            ),
        ),
        PoseGuide(
            id = "s_look_back",
            name = "Walk Away Glance",
            category = PoseCategory.STANDING,
            tip = "Step away on right third and turn head back",
            heads = listOf(PoseCircle(0.60f, 0.19f, 0.062f)),
            strokes = listOf(
                listOf(0.50f to 0.30f, 0.62f to 0.28f, 0.72f to 0.31f),
                listOf(0.52f to 0.30f, 0.54f to 0.54f, 0.49f to 0.87f),
                listOf(0.70f to 0.31f, 0.67f to 0.54f, 0.72f to 0.88f),
                listOf(0.50f to 0.30f, 0.45f to 0.48f, 0.47f to 0.58f),
            ),
        ),
        PoseGuide(
            id = "s_jacket_sling",
            name = "Jacket Over Shoulder",
            category = PoseCategory.STANDING,
            tip = "Hook one hand over shoulder for an effortless editorial line",
            heads = listOf(PoseCircle(0.47f, 0.18f, 0.064f)),
            strokes = listOf(
                listOf(0.35f to 0.30f, 0.47f to 0.27f, 0.60f to 0.30f),
                listOf(0.60f to 0.30f, 0.67f to 0.42f, 0.58f to 0.30f),
                listOf(0.37f to 0.30f, 0.39f to 0.54f, 0.37f to 0.88f),
                listOf(0.57f to 0.30f, 0.55f to 0.54f, 0.59f to 0.88f),
            ),
        ),

        // ── SEATED ──
        PoseGuide(
            id = "t_cafe_table",
            name = "Café Table",
            category = PoseCategory.SEATED,
            tip = "Lean elbows gently onto table with cup in foreground",
            heads = listOf(PoseCircle(0.50f, 0.27f, 0.088f)),
            strokes = listOf(
                listOf(0.14f to 0.68f, 0.86f to 0.68f), // Table edge
                listOf(0.32f to 0.43f, 0.50f to 0.39f, 0.68f to 0.43f),
                listOf(0.32f to 0.43f, 0.28f to 0.60f, 0.42f to 0.68f),
                listOf(0.68f to 0.43f, 0.72f to 0.60f, 0.58f to 0.68f),
                listOf(0.36f to 0.43f, 0.38f to 0.68f),
                listOf(0.64f to 0.43f, 0.62f to 0.68f),
            ),
        ),
        PoseGuide(
            id = "t_steps_sit",
            name = "Street Steps",
            category = PoseCategory.SEATED,
            tip = "Stagger knees on two steps to elongate leg lines",
            heads = listOf(PoseCircle(0.48f, 0.24f, 0.068f)),
            strokes = listOf(
                listOf(0.36f to 0.36f, 0.48f to 0.33f, 0.60f to 0.36f),
                listOf(0.38f to 0.36f, 0.40f to 0.58f, 0.28f to 0.62f, 0.32f to 0.85f),
                listOf(0.58f to 0.36f, 0.56f to 0.58f, 0.68f to 0.68f, 0.64f to 0.89f),
                listOf(0.36f to 0.36f, 0.33f to 0.52f, 0.42f to 0.59f),
                listOf(0.60f to 0.36f, 0.64f to 0.54f, 0.58f to 0.64f),
            ),
        ),
        PoseGuide(
            id = "t_chair_cross",
            name = "Crossed-Leg Chair",
            category = PoseCategory.SEATED,
            tip = "Sit on front edge of chair and angle knees 45°",
            heads = listOf(PoseCircle(0.54f, 0.22f, 0.068f)),
            strokes = listOf(
                listOf(0.42f to 0.34f, 0.54f to 0.31f, 0.66f to 0.34f),
                listOf(0.44f to 0.34f, 0.46f to 0.57f, 0.32f to 0.60f, 0.38f to 0.86f),
                listOf(0.64f to 0.34f, 0.60f to 0.57f, 0.40f to 0.62f, 0.26f to 0.82f),
                listOf(0.42f to 0.34f, 0.40f to 0.52f, 0.48f to 0.57f),
            ),
        ),
        PoseGuide(
            id = "t_window_sill",
            name = "Window Light",
            category = PoseCategory.SEATED,
            tip = "Turn face toward natural side window light",
            heads = listOf(PoseCircle(0.38f, 0.27f, 0.072f)),
            strokes = listOf(
                listOf(0.16f to 0.14f, 0.16f to 0.86f), // Window frame
                listOf(0.30f to 0.39f, 0.40f to 0.36f, 0.52f to 0.40f),
                listOf(0.32f to 0.39f, 0.36f to 0.60f, 0.60f to 0.62f, 0.68f to 0.84f),
                listOf(0.50f to 0.40f, 0.52f to 0.58f, 0.64f to 0.72f),
            ),
        ),
        PoseGuide(
            id = "t_floor_editorial",
            name = "Floor Editorial",
            category = PoseCategory.SEATED,
            tip = "Support torso on one hand and extend legs diagonally",
            heads = listOf(PoseCircle(0.38f, 0.36f, 0.072f)),
            strokes = listOf(
                listOf(0.26f to 0.48f, 0.38f to 0.45f, 0.50f to 0.49f),
                listOf(0.26f to 0.48f, 0.20f to 0.70f, 0.24f to 0.78f),
                listOf(0.48f to 0.49f, 0.52f to 0.68f, 0.76f to 0.74f, 0.84f to 0.84f),
                listOf(0.36f to 0.68f, 0.60f to 0.62f, 0.68f to 0.82f),
            ),
        ),

        // ── SELFIE & MIRROR ──
        PoseGuide(
            id = "m_mirror_outfit",
            name = "Mirror Full Fit",
            category = PoseCategory.SELFIE,
            tip = "Hold phone at chest height and pop one leg forward",
            heads = listOf(PoseCircle(0.50f, 0.18f, 0.064f)),
            strokes = listOf(
                listOf(0.38f to 0.30f, 0.50f to 0.27f, 0.62f to 0.30f),
                listOf(0.62f to 0.30f, 0.66f to 0.44f, 0.56f to 0.38f), // Phone hand
                listOf(0.53f to 0.33f, 0.59f to 0.33f, 0.59f to 0.42f, 0.53f to 0.42f, 0.53f to 0.33f), // Phone
                listOf(0.40f to 0.30f, 0.42f to 0.54f, 0.38f to 0.88f),
                listOf(0.58f to 0.30f, 0.57f to 0.54f, 0.63f to 0.88f),
            ),
        ),
        PoseGuide(
            id = "m_mirror_conceal",
            name = "Phone Face Hide",
            category = PoseCategory.SELFIE,
            tip = "Frame phone over lower face for minimalist mirror shot",
            heads = listOf(PoseCircle(0.50f, 0.25f, 0.088f)),
            strokes = listOf(
                listOf(0.46f to 0.25f, 0.54f to 0.25f, 0.54f to 0.38f, 0.46f to 0.38f, 0.46f to 0.25f),
                listOf(0.28f to 0.45f, 0.42f to 0.40f),
                listOf(0.72f to 0.45f, 0.58f to 0.40f),
                listOf(0.28f to 0.45f, 0.24f to 0.86f),
                listOf(0.72f to 0.45f, 0.76f to 0.86f),
            ),
        ),
        PoseGuide(
            id = "m_close_selfie",
            name = "Golden Close Selfie",
            category = PoseCategory.SELFIE,
            tip = "Hold camera slightly above eye-line on upper third",
            heads = listOf(PoseCircle(0.52f, 0.38f, 0.145f)),
            strokes = listOf(
                listOf(0.20f to 0.88f, 0.26f to 0.64f, 0.42f to 0.55f),
                listOf(0.84f to 0.88f, 0.78f to 0.64f, 0.62f to 0.55f),
            ),
        ),
        PoseGuide(
            id = "m_coffee_selfie",
            name = "Coffee & Selfie",
            category = PoseCategory.SELFIE,
            tip = "Hold cup near collarbones for relaxed lifestyle depth",
            heads = listOf(PoseCircle(0.46f, 0.32f, 0.12f)),
            strokes = listOf(
                listOf(0.22f to 0.86f, 0.26f to 0.58f, 0.38f to 0.49f),
                listOf(0.74f to 0.86f, 0.70f to 0.58f, 0.56f to 0.49f),
                listOf(0.56f to 0.54f, 0.68f to 0.54f, 0.66f to 0.72f, 0.58f to 0.72f, 0.56f to 0.54f), // Cup
            ),
        ),
        PoseGuide(
            id = "m_car_window",
            name = "Passenger Window",
            category = PoseCategory.SELFIE,
            tip = "Lean cheek lightly against hand near sunlit side window",
            heads = listOf(PoseCircle(0.56f, 0.35f, 0.125f)),
            strokes = listOf(
                listOf(0.24f to 0.86f, 0.32f to 0.60f, 0.46f to 0.51f),
                listOf(0.84f to 0.86f, 0.80f to 0.58f, 0.66f to 0.50f),
                listOf(0.74f to 0.76f, 0.70f to 0.52f, 0.67f to 0.40f),
            ),
        ),

        // ── COUPLES ──
        PoseGuide(
            id = "c_forehead_touch",
            name = "Forehead Touch",
            category = PoseCategory.COUPLES,
            tip = "Stand close facing each other with noses nearly touching",
            heads = listOf(
                PoseCircle(0.41f, 0.30f, 0.095f),
                PoseCircle(0.59f, 0.33f, 0.090f),
            ),
            strokes = listOf(
                listOf(0.22f to 0.86f, 0.25f to 0.50f, 0.38f to 0.43f),
                listOf(0.78f to 0.86f, 0.74f to 0.52f, 0.62f to 0.45f),
                listOf(0.46f to 0.46f, 0.50f to 0.62f, 0.54f to 0.48f),
            ),
        ),
        PoseGuide(
            id = "c_walk_hands",
            name = "Walking Together",
            category = PoseCategory.COUPLES,
            tip = "Walk slowly holding hands while looking at each other",
            heads = listOf(
                PoseCircle(0.36f, 0.20f, 0.058f),
                PoseCircle(0.64f, 0.22f, 0.056f),
            ),
            strokes = listOf(
                listOf(0.26f to 0.31f, 0.36f to 0.28f, 0.45f to 0.31f),
                listOf(0.28f to 0.31f, 0.30f to 0.56f, 0.26f to 0.87f),
                listOf(0.43f to 0.31f, 0.41f to 0.56f, 0.44f to 0.87f),
                listOf(0.55f to 0.33f, 0.64f to 0.30f, 0.73f to 0.33f),
                listOf(0.57f to 0.33f, 0.58f to 0.57f, 0.56f to 0.87f),
                listOf(0.71f to 0.33f, 0.69f to 0.57f, 0.73f to 0.87f),
                listOf(0.45f to 0.31f, 0.50f to 0.52f, 0.55f to 0.33f), // Joined hands
            ),
        ),
        PoseGuide(
            id = "c_back_hug",
            name = "Candid Embrace",
            category = PoseCategory.COUPLES,
            tip = "Wrap arms around from behind with cheeks close together",
            heads = listOf(
                PoseCircle(0.45f, 0.27f, 0.082f),
                PoseCircle(0.56f, 0.31f, 0.080f),
            ),
            strokes = listOf(
                listOf(0.28f to 0.86f, 0.30f to 0.46f, 0.44f to 0.39f),
                listOf(0.72f to 0.86f, 0.70f to 0.48f, 0.58f to 0.42f),
                listOf(0.32f to 0.56f, 0.50f to 0.62f, 0.66f to 0.58f),
            ),
        ),
        PoseGuide(
            id = "c_side_shoulder",
            name = "Shoulder Lean",
            category = PoseCategory.COUPLES,
            tip = "Rest head lightly on partner's shoulder for warm intimacy",
            heads = listOf(
                PoseCircle(0.42f, 0.28f, 0.088f),
                PoseCircle(0.57f, 0.34f, 0.084f),
            ),
            strokes = listOf(
                listOf(0.22f to 0.86f, 0.26f to 0.46f, 0.42f to 0.40f, 0.52f to 0.44f),
                listOf(0.76f to 0.86f, 0.72f to 0.52f, 0.60f to 0.45f),
            ),
        ),

        // ── EDITORIAL ──
        PoseGuide(
            id = "e_low_angle_hero",
            name = "Low-Angle Hero",
            category = PoseCategory.EDITORIAL,
            tip = "Drop camera to waist level and tilt up for dramatic scale",
            heads = listOf(PoseCircle(0.50f, 0.16f, 0.056f)),
            strokes = listOf(
                listOf(0.37f to 0.26f, 0.50f to 0.23f, 0.63f to 0.26f),
                listOf(0.39f to 0.26f, 0.41f to 0.50f, 0.33f to 0.90f),
                listOf(0.61f to 0.26f, 0.59f to 0.50f, 0.67f to 0.90f),
                listOf(0.37f to 0.26f, 0.30f to 0.44f, 0.34f to 0.54f),
                listOf(0.63f to 0.26f, 0.70f to 0.44f, 0.66f to 0.54f),
            ),
        ),
        PoseGuide(
            id = "e_negative_space",
            name = "Minimal Thirds",
            category = PoseCategory.EDITORIAL,
            tip = "Place figure cleanly on right third against open architecture",
            heads = listOf(PoseCircle(0.69f, 0.44f, 0.048f)),
            strokes = listOf(
                listOf(0.61f to 0.53f, 0.69f to 0.50f, 0.77f to 0.53f),
                listOf(0.63f to 0.53f, 0.64f to 0.70f, 0.62f to 0.89f),
                listOf(0.75f to 0.53f, 0.74f to 0.70f, 0.76f to 0.89f),
            ),
        ),
        PoseGuide(
            id = "e_doorway_frame",
            name = "Doorway Frame",
            category = PoseCategory.EDITORIAL,
            tip = "Use a doorframe or archway to create natural frame-within-frame",
            heads = listOf(PoseCircle(0.50f, 0.25f, 0.062f)),
            strokes = listOf(
                listOf(0.20f to 0.90f, 0.20f to 0.12f, 0.80f to 0.12f, 0.80f to 0.90f), // Arch/door
                listOf(0.39f to 0.36f, 0.50f to 0.33f, 0.61f to 0.36f),
                listOf(0.39f to 0.36f, 0.26f to 0.30f, 0.21f to 0.30f), // Hand on frame
                listOf(0.41f to 0.36f, 0.43f to 0.58f, 0.41f to 0.88f),
                listOf(0.59f to 0.36f, 0.57f to 0.58f, 0.60f to 0.88f),
            ),
        ),
        PoseGuide(
            id = "e_dynamic_turn",
            name = "Motion Turn",
            category = PoseCategory.EDITORIAL,
            tip = "Spin slightly into the frame for natural coat/hair movement",
            heads = listOf(PoseCircle(0.46f, 0.20f, 0.064f)),
            strokes = listOf(
                listOf(0.35f to 0.32f, 0.48f to 0.29f, 0.62f to 0.33f),
                listOf(0.35f to 0.32f, 0.26f to 0.46f, 0.34f to 0.54f),
                listOf(0.62f to 0.33f, 0.72f to 0.46f, 0.64f to 0.56f),
                listOf(0.39f to 0.32f, 0.36f to 0.58f, 0.30f to 0.88f),
                listOf(0.58f to 0.33f, 0.62f to 0.58f, 0.68f to 0.88f),
            ),
        ),
    )

    fun byCategory(category: PoseCategory): List<PoseGuide> = poses.filter { it.category == category }

    fun drawPoseOverlay(
        scope: DrawScope,
        pose: PoseGuide,
        frameLeft: Float,
        frameTop: Float,
        frameWidth: Float,
        frameHeight: Float,
        mirrorHorizontal: Boolean,
        opacity: Float,
        accentColor: Color = Color(0xFFF4F2EC),
    ) {
        fun mapX(nx: Float): Float {
            val x = if (mirrorHorizontal) 1f - nx else nx
            return frameLeft + x * frameWidth
        }

        fun mapY(ny: Float): Float = frameTop + ny * frameHeight

        val shadowColor = Color.Black.copy(alpha = (opacity * 0.45f).coerceIn(0f, 1f))
        val lineColor = accentColor.copy(alpha = opacity.coerceIn(0.1f, 0.95f))

        val shadowStroke = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val mainStroke = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        pose.heads.forEach { head ->
            val center = Offset(mapX(head.cx), mapY(head.cy))
            val radius = head.radius * minOf(frameWidth, frameHeight)
            scope.drawCircle(color = shadowColor, radius = radius, center = center, style = shadowStroke)
            scope.drawCircle(color = lineColor, radius = radius, center = center, style = mainStroke)
        }

        pose.strokes.forEach { pts ->
            if (pts.size < 2) return@forEach
            val path = Path().apply {
                moveTo(mapX(pts[0].first), mapY(pts[0].second))
                if (pts.size == 2) {
                    lineTo(mapX(pts[1].first), mapY(pts[1].second))
                } else {
                    for (i in 1 until pts.size - 1) {
                        val cx = mapX(pts[i].first)
                        val cy = mapY(pts[i].second)
                        val nx = mapX(pts[i + 1].first)
                        val ny = mapY(pts[i + 1].second)
                        quadraticTo(cx, cy, (cx + nx) * 0.5f, (cy + ny) * 0.5f)
                    }
                    lineTo(mapX(pts.last().first), mapY(pts.last().second))
                }
            }
            scope.drawPath(path = path, color = shadowColor, style = shadowStroke)
            scope.drawPath(path = path, color = lineColor, style = mainStroke)
        }
    }
}
