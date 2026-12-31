package com.example.agentpad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 手绘线性图标集（24×24）：不依赖 material-icons-extended，统一 1.8 描边、圆头圆角，
 * 通过 Icon(tint = ...) 上色。全部由 PathBuilder 直接绘制，不包含任何方框文字占位。
 */
object AppIcons {
    val Menu: ImageVector by lazy { icon("Menu") { stroke { M(4f, 7f); H(20f); M(4f, 12f); H(20f); M(4f, 17f); H(20f) } } }
    val Plus: ImageVector by lazy { icon("Plus") { stroke { M(12f, 5f); V(19f); M(5f, 12f); H(19f) } } }
    val Close: ImageVector by lazy { icon("Close") { stroke { M(6f, 6f); L(18f, 18f); M(18f, 6f); L(6f, 18f) } } }
    val Check: ImageVector by lazy { icon("Check") { stroke(2f) { M(5f, 12.5f); L(9.8f, 17.2f); L(19f, 7.4f) } } }
    val ChevronRight: ImageVector by lazy { icon("ChevronRight") { stroke { M(9.5f, 6f); L(15.5f, 12f); L(9.5f, 18f) } } }
    val ChevronDown: ImageVector by lazy { icon("ChevronDown") { stroke { M(6f, 9.5f); L(12f, 15.5f); L(18f, 9.5f) } } }
    val ChevronLeft: ImageVector by lazy { icon("ChevronLeft") { stroke { M(14.5f, 6f); L(8.5f, 12f); L(14.5f, 18f) } } }
    val ArrowUp: ImageVector by lazy { icon("ArrowUp") { stroke(2f) { M(12f, 19f); L(12f, 5f); M(6f, 11f); L(12f, 5f); L(18f, 11f) } } }
    val ArrowUpRight: ImageVector by lazy { icon("ArrowUpRight") { stroke { M(7f, 17f); L(17f, 7f); M(9f, 7f); H(17f); V(15f) } } }
    val ArrowRight: ImageVector by lazy { icon("ArrowRight") { stroke { M(5f, 12f); H(19f); M(13f, 6f); L(19f, 12f); L(13f, 18f) } } }

    val Search: ImageVector by lazy {
        icon("Search") {
            stroke { circle(11f, 11f, 6.5f); M(16f, 16f); L(20.5f, 20.5f) }
        }
    }

    val Paperclip: ImageVector by lazy {
        icon("Paperclip") {
            stroke(1.9f) {
                M(8.6f, 7f); V(15.5f)
                C(8.6f, 17.3f, 10f, 18.7f, 11.9f, 18.7f)
                C(13.8f, 18.7f, 15.2f, 17.3f, 15.2f, 15.5f)
                V(7f)
                C(15.2f, 5.2f, 13.8f, 3.9f, 12f, 3.9f)
                C(10.2f, 3.9f, 8.8f, 5.2f, 8.8f, 7f)
                V(15.2f)
                C(8.8f, 16.8f, 10.1f, 18f, 11.9f, 18f)
                C(13.2f, 18f, 14.2f, 17.2f, 14.6f, 16f)
            }
        }
    }

    /** 右侧栏（侧边栏）图标：圆角面板 + 右侧分栏线。 */
    val PanelRight: ImageVector by lazy {
        icon("PanelRight") {
            stroke {
                rrect(3f, 4.5f, 18f, 15f, 3.2f)
                M(14.8f, 5.2f); V(18.8f)
            }
        }
    }

    val Folder: ImageVector by lazy {
        icon("Folder") {
            stroke {
                M(3.5f, 7.5f)
                C(3.5f, 6.4f, 4.4f, 5.5f, 5.5f, 5.5f)
                H(9.2f); L(11.3f, 7.5f); H(18.5f)
                C(19.6f, 7.5f, 20.5f, 8.4f, 20.5f, 9.5f)
                V(17f)
                C(20.5f, 18.1f, 19.6f, 19f, 18.5f, 19f)
                H(5.5f)
                C(4.4f, 19f, 3.5f, 18.1f, 3.5f, 17f)
                Z()
            }
        }
    }

    val FolderStar: ImageVector by lazy {
        icon("FolderStar") {
            stroke {
                M(3.5f, 7.5f)
                C(3.5f, 6.4f, 4.4f, 5.5f, 5.5f, 5.5f)
                H(9.2f); L(11.3f, 7.5f); H(18.5f)
                C(19.6f, 7.5f, 20.5f, 8.4f, 20.5f, 9.5f)
                V(17f)
                C(20.5f, 18.1f, 19.6f, 19f, 18.5f, 19f)
                H(5.5f)
                C(4.4f, 19f, 3.5f, 18.1f, 3.5f, 17f)
                Z()
            }
            fill {
                M(12f, 10.4f); L(13f, 12.5f); L(15.3f, 12.8f); L(13.6f, 14.4f)
                L(14.1f, 16.7f); L(12f, 15.5f); L(9.9f, 16.7f); L(10.4f, 14.4f)
                L(8.7f, 12.8f); L(11f, 12.5f); Z()
            }
        }
    }

    val AtSign: ImageVector by lazy {
        icon("AtSign") {
            stroke {
                circle(12f, 12f, 8.4f)
                circle(12f, 12f, 3.5f)
                M(15.5f, 12f); V(13.3f)
                C(15.5f, 14.9f, 16.5f, 16f, 18f, 16f)
                C(19.4f, 16f, 20.2f, 14.6f, 20.2f, 12.6f)
            }
        }
    }

    val Scissors: ImageVector by lazy {
        icon("Scissors") {
            stroke {
                circle(6.3f, 6.8f, 2.4f)
                circle(6.3f, 17.2f, 2.4f)
                M(8.3f, 8.3f); L(20f, 18.5f)
                M(8.3f, 15.7f); L(20f, 5.5f)
            }
        }
    }

    val Crop: ImageVector by lazy {
        icon("Crop") {
            stroke {
                M(6.5f, 3f); V(17.5f); H(21f)
                M(3f, 6.5f); H(17.5f); V(21f)
            }
        }
    }

    val Sliders: ImageVector by lazy {
        icon("Sliders") {
            stroke {
                M(4f, 7f); H(20f)
                M(4f, 12f); H(20f)
                M(4f, 17f); H(20f)
            }
            fill {
                circle(15f, 7f, 2.1f)
                circle(9f, 12f, 2.1f)
                circle(16f, 17f, 2.1f)
            }
        }
    }

    val Sparkle: ImageVector by lazy {
        icon("Sparkle") {
            fill {
                M(11f, 2.8f)
                C(11.8f, 7f, 13.4f, 8.6f, 17.6f, 9.4f)
                C(13.4f, 10.2f, 11.8f, 11.8f, 11f, 16f)
                C(10.2f, 11.8f, 8.6f, 10.2f, 4.4f, 9.4f)
                C(8.6f, 8.6f, 10.2f, 7f, 11f, 2.8f)
                Z()
                M(18.2f, 14.2f)
                C(18.5f, 16.1f, 19.4f, 17f, 21.3f, 17.3f)
                C(19.4f, 17.6f, 18.5f, 18.5f, 18.2f, 20.4f)
                C(17.9f, 18.5f, 17f, 17.6f, 15.1f, 17.3f)
                C(17f, 17f, 17.9f, 16.1f, 18.2f, 14.2f)
                Z()
            }
        }
    }

    /** 五角星：输入区「AI 增强提示词」按钮。 */
    val Star: ImageVector by lazy {
        icon("Star") {
            stroke(1.8f) {
                M(12f, 3.2f); L(14.7f, 9.1f); L(21.1f, 9.9f); L(16.4f, 14.3f)
                L(17.7f, 20.6f); L(12f, 17.4f); L(6.3f, 20.6f); L(7.6f, 14.3f)
                L(2.9f, 9.9f); L(9.3f, 9.1f); Z()
            }
        }
    }

    val Expert: ImageVector by lazy {
        icon("Expert") {
            stroke {
                circle(9.3f, 7.8f, 3.4f)
                M(2.9f, 19.4f)
                C(2.9f, 15.7f, 5.7f, 13.2f, 9.3f, 13.2f)
                C(10.8f, 13.2f, 12.2f, 13.7f, 13.4f, 14.6f)
                M(14.8f, 17.2f); L(17f, 19.4f); L(21.2f, 15.2f)
            }
        }
    }

    val Wand: ImageVector by lazy {
        icon("Wand") {
            stroke {
                M(4.2f, 19.8f); L(14.6f, 9.4f)
                M(16.3f, 3.2f); L(17.5f, 6.4f); L(20.7f, 7.6f); L(17.5f, 8.8f)
                L(16.3f, 12f); L(15.1f, 8.8f); L(11.9f, 7.6f); L(15.1f, 6.4f); Z()
                M(19.2f, 13.4f); V(18.2f); M(16.8f, 15.8f); H(21.6f)
            }
        }
    }

    val Plug: ImageVector by lazy {
        icon("Plug") {
            stroke {
                M(9f, 3f); V(7.5f)
                M(15f, 3f); V(7.5f)
                M(7f, 7.5f); H(17f); V(11.5f)
                C(17f, 14.5f, 14.8f, 17f, 12f, 17f)
                C(9.2f, 17f, 7f, 14.5f, 7f, 11.5f)
                Z()
                M(12f, 17f); V(21f)
            }
        }
    }

    val Chat: ImageVector by lazy {
        icon("Chat") {
            stroke {
                M(5f, 5.5f); H(19f)
                C(20.1f, 5.5f, 21f, 6.4f, 21f, 7.5f)
                V(15f)
                C(21f, 16.1f, 20.1f, 17f, 19f, 17f)
                H(11.2f); L(6.2f, 20.8f); V(17f)
                H(5f)
                C(3.9f, 17f, 3f, 16.1f, 3f, 15f)
                V(7.5f)
                C(3f, 6.4f, 3.9f, 5.5f, 5f, 5.5f)
                Z()
                M(8f, 10.2f); H(16f); M(8f, 13.2f); H(13f)
            }
        }
    }

    val Blocks: ImageVector by lazy {
        icon("Blocks") {
            stroke {
                rrect(4f, 4f, 6.6f, 6.6f, 2f)
                rrect(13.4f, 4f, 6.6f, 6.6f, 2f)
                rrect(4f, 13.4f, 6.6f, 6.6f, 2f)
                circle(16.7f, 16.7f, 3.3f)
            }
        }
    }

    val Alarm: ImageVector by lazy {
        icon("Alarm") {
            stroke {
                circle(12f, 13f, 7.6f)
                M(12f, 8.6f); V(13f); L(15f, 15f)
                M(5.2f, 5f); L(7.6f, 3.2f)
                M(18.8f, 5f); L(16.4f, 3.2f)
            }
        }
    }

    val Book: ImageVector by lazy {
        icon("Book") {
            stroke {
                M(5f, 5.5f)
                C(5f, 4.1f, 6.1f, 3f, 7.5f, 3f)
                H(19f); V(19.5f); H(7.5f)
                C(6.1f, 19.5f, 5f, 18.4f, 5f, 17f)
                Z()
                M(5f, 17f)
                C(5f, 15.6f, 6.1f, 14.5f, 7.5f, 14.5f)
                H(19f)
            }
        }
    }

    val Robot: ImageVector by lazy {
        icon("Robot") {
            stroke {
                rrect(4.5f, 7.5f, 15f, 11f, 4f)
                M(12f, 7.5f); V(5f)
                circle(12f, 3.8f, 1.2f)
                M(9.2f, 15.6f); H(14.8f)
                M(2.6f, 11.5f); V(14.5f)
                M(21.4f, 11.5f); V(14.5f)
            }
            fill {
                circle(9.3f, 12.1f, 1.25f)
                circle(14.7f, 12.1f, 1.25f)
            }
        }
    }

    val Compass: ImageVector by lazy {
        icon("Compass") {
            stroke {
                circle(12f, 12f, 8.5f)
                M(15.4f, 8.6f); L(13.5f, 13.5f); L(8.6f, 15.4f); L(10.5f, 10.5f); Z()
                M(12f, 2.8f); V(4.2f)
            }
        }
    }

    val Server: ImageVector by lazy {
        icon("Server") {
            stroke {
                rrect(4f, 4.5f, 16f, 6f, 2.5f)
                rrect(4f, 13.5f, 16f, 6f, 2.5f)
                M(11f, 7.5f); H(17f)
                M(11f, 16.5f); H(17f)
            }
            fill {
                circle(8f, 7.5f, 1.1f)
                circle(8f, 16.5f, 1.1f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            stroke {
                circle(12f, 12f, 3.4f)
                M(12f, 2.8f); V(5.6f)
                M(12f, 18.4f); V(21.2f)
                M(2.8f, 12f); H(5.6f)
                M(18.4f, 12f); H(21.2f)
                M(5.5f, 5.5f); L(7.5f, 7.5f)
                M(16.5f, 16.5f); L(18.5f, 18.5f)
                M(18.5f, 5.5f); L(16.5f, 7.5f)
                M(7.5f, 16.5f); L(5.5f, 18.5f)
            }
        }
    }

    val User: ImageVector by lazy {
        icon("User") {
            stroke {
                circle(12f, 8f, 4f)
                M(4.5f, 20f)
                C(4.5f, 16.4f, 7.8f, 14f, 12f, 14f)
                C(16.2f, 14f, 19.5f, 16.4f, 19.5f, 20f)
            }
        }
    }

    val Info: ImageVector by lazy {
        icon("Info") {
            stroke {
                circle(12f, 12f, 9f)
                M(12f, 11f); V(16.5f)
            }
            fill { circle(12f, 7.8f, 1.15f) }
        }
    }

    val Trash: ImageVector by lazy {
        icon("Trash") {
            stroke {
                M(4f, 7f); H(20f)
                M(9.5f, 7f); V(4.5f); H(14.5f); V(7f)
                M(6.2f, 7f); L(7.1f, 20f); H(16.9f); L(17.8f, 7f)
                M(10.2f, 11f); V(16.5f)
                M(13.8f, 11f); V(16.5f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        icon("Copy") {
            stroke {
                rrect(8.5f, 8.5f, 11.5f, 11.5f, 2.5f)
                M(5.5f, 15.5f)
                C(4.4f, 15.5f, 3.5f, 14.6f, 3.5f, 13.5f)
                V(5.5f)
                C(3.5f, 4.4f, 4.4f, 3.5f, 5.5f, 3.5f)
                H(13.5f)
                C(14.6f, 3.5f, 15.5f, 4.4f, 15.5f, 5.5f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            stroke {
                M(20f, 12f)
                C(20f, 16.4f, 16.4f, 20f, 12f, 20f)
                C(7.6f, 20f, 4f, 16.4f, 4f, 12f)
                C(4f, 7.6f, 7.6f, 4f, 12f, 4f)
                C(14.4f, 4f, 16.6f, 5f, 18.2f, 6.7f)
                M(18.6f, 3.4f); V(7.1f); H(14.9f)
            }
        }
    }

    val Code: ImageVector by lazy {
        icon("Code") {
            stroke {
                M(8.5f, 7.5f); L(4f, 12f); L(8.5f, 16.5f)
                M(15.5f, 7.5f); L(20f, 12f); L(15.5f, 16.5f)
                M(13.5f, 5.5f); L(10.5f, 18.5f)
            }
        }
    }

    val Pen: ImageVector by lazy {
        icon("Pen") {
            stroke {
                M(4f, 20f); L(8.6f, 19f); L(19.3f, 8.3f)
                C(20.1f, 7.5f, 20.1f, 6.2f, 19.3f, 5.4f)
                L(18.6f, 4.7f)
                C(17.8f, 3.9f, 16.5f, 3.9f, 15.7f, 4.7f)
                L(5f, 15.4f); Z()
                M(13.6f, 6.8f); L(17.2f, 10.4f)
            }
        }
    }

    val Chart: ImageVector by lazy {
        icon("Chart") {
            stroke {
                M(4f, 4f); V(20f); H(20f)
                M(7.5f, 16f); L(11.5f, 11.5f); L(14.5f, 14f); L(19.5f, 8f)
                M(19.5f, 8f); H(16f)
                M(19.5f, 8f); V(11.5f)
            }
        }
    }

    val Globe: ImageVector by lazy {
        icon("Globe") {
            stroke {
                circle(12f, 12f, 8.5f)
                M(3.5f, 12f); H(20.5f)
                M(12f, 3.5f)
                C(9.4f, 6f, 8.2f, 8.8f, 8.2f, 12f)
                C(8.2f, 15.2f, 9.4f, 18f, 12f, 20.5f)
                C(14.6f, 18f, 15.8f, 15.2f, 15.8f, 12f)
                C(15.8f, 8.8f, 14.6f, 6f, 12f, 3.5f)
                Z()
            }
        }
    }

    val Table: ImageVector by lazy {
        icon("Table") {
            stroke {
                rrect(3.5f, 4.5f, 17f, 15f, 3f)
                M(3.5f, 9.5f); H(20.5f)
                M(3.5f, 14.5f); H(20.5f)
                M(9.5f, 9.5f); V(19.5f)
                M(15f, 9.5f); V(19.5f)
            }
        }
    }

    val FileText: ImageVector by lazy {
        icon("FileText") {
            stroke {
                M(6.5f, 3.5f); H(14f); L(18.5f, 8f); V(20.5f); H(6.5f); Z()
                M(14f, 3.5f); V(8f); H(18.5f)
                M(9f, 12.5f); H(16f)
                M(9f, 16.3f); H(14f)
            }
        }
    }

    val ImageIcon: ImageVector by lazy {
        icon("Image") {
            stroke {
                rrect(3.5f, 4.5f, 17f, 15f, 3f)
                circle(8.5f, 9.5f, 1.5f)
                M(4.5f, 17f); L(9.5f, 12.8f); L(13f, 15.8f); L(16f, 13.2f); L(20f, 16.8f)
            }
        }
    }

    val Upload: ImageVector by lazy {
        icon("Upload") {
            stroke {
                M(12f, 15.5f); V(4.5f)
                M(8f, 8.5f); L(12f, 4.5f); L(16f, 8.5f)
                M(4.5f, 15f); V(18.5f)
                C(4.5f, 19.6f, 5.4f, 20.5f, 6.5f, 20.5f)
                H(17.5f)
                C(18.6f, 20.5f, 19.5f, 19.6f, 19.5f, 18.5f)
                V(15f)
            }
        }
    }

    val Droplet: ImageVector by lazy {
        icon("Droplet") {
            stroke {
                M(12f, 3.2f)
                C(9f, 7f, 6.5f, 10f, 6.5f, 14f)
                C(6.5f, 17.1f, 9f, 19.8f, 12f, 19.8f)
                C(15f, 19.8f, 17.5f, 17.1f, 17.5f, 14f)
                C(17.5f, 10f, 15f, 7f, 12f, 3.2f)
                Z()
                M(9.3f, 14.5f)
                C(9.4f, 16.2f, 10.6f, 17.3f, 12.3f, 17.4f)
            }
        }
    }

    val Layers: ImageVector by lazy {
        icon("Layers") {
            stroke {
                rrect(3f, 4f, 18f, 16f, 4f)
                M(3f, 9.5f); H(21f)
                M(9f, 9.5f); V(20f)
            }
        }
    }

    val Sun: ImageVector by lazy {
        icon("Sun") {
            stroke {
                circle(12f, 12f, 4f)
                M(12f, 2.8f); V(5.2f); M(12f, 18.8f); V(21.2f)
                M(2.8f, 12f); H(5.2f); M(18.8f, 12f); H(21.2f)
                M(5.5f, 5.5f); L(7.2f, 7.2f); M(16.8f, 16.8f); L(18.5f, 18.5f)
                M(18.5f, 5.5f); L(16.8f, 7.2f); M(7.2f, 16.8f); L(5.5f, 18.5f)
            }
        }
    }

    val Moon: ImageVector by lazy {
        icon("Moon") {
            stroke {
                M(20f, 14.5f)
                C(18.7f, 15.2f, 17.2f, 15.6f, 15.6f, 15.6f)
                C(11f, 15.6f, 7.3f, 11.9f, 7.3f, 7.3f)
                C(7.3f, 6.2f, 7.5f, 5.2f, 7.9f, 4.2f)
                C(5.2f, 5.8f, 3.5f, 8.6f, 3.5f, 11.9f)
                C(3.5f, 16.7f, 7.4f, 20.5f, 12.1f, 20.5f)
                C(15.5f, 20.5f, 18.4f, 18.7f, 20f, 14.5f)
                Z()
            }
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop") {
            fill { rrect(6f, 6f, 12f, 12f, 3.2f) }
        }
    }

    /** 芯片：方形封装 + 四周引脚 + 中央核心。 */
    val Chip: ImageVector by lazy {
        icon("Chip") {
            stroke {
                rrect(6.5f, 6.5f, 11f, 11f, 2.4f)
                rrect(10f, 10f, 4f, 4f, 1.2f)
                M(9.5f, 3f); V(6.5f); M(14.5f, 3f); V(6.5f)
                M(9.5f, 17.5f); V(21f); M(14.5f, 17.5f); V(21f)
                M(3f, 9.5f); H(6.5f); M(3f, 14.5f); H(6.5f)
                M(17.5f, 9.5f); H(21f); M(17.5f, 14.5f); H(21f)
            }
        }
    }

    /** 下载：向下箭头 + 底部托盘。 */
    val Download: ImageVector by lazy {
        icon("Download") {
            stroke {
                M(12f, 4f); V(15f)
                M(7.5f, 10.8f); L(12f, 15.3f); L(16.5f, 10.8f)
                M(4.5f, 16f); V(18.5f)
                C(4.5f, 19.6f, 5.4f, 20.5f, 6.5f, 20.5f)
                H(17.5f)
                C(18.6f, 20.5f, 19.5f, 19.6f, 19.5f, 18.5f)
                V(16f)
            }
        }
    }

    /** 硬盘：扁平盒体 + 指示灯。 */
    val HardDrive: ImageVector by lazy {
        icon("HardDrive") {
            stroke {
                rrect(3.5f, 6.5f, 17f, 11f, 3f)
                M(3.5f, 13.5f); H(20.5f)
            }
            fill {
                circle(7.2f, 15.2f, 1f)
                circle(10.6f, 15.2f, 1f)
            }
        }
    }

    /** 键盘：圆角外框 + 两排键点 + 空格条。 */
    val Keyboard: ImageVector by lazy {
        icon("Keyboard") {
            stroke {
                rrect(2.5f, 6f, 19f, 12f, 2.8f)
                listOf(5.5f, 8.0f, 10.5f, 13.0f, 15.5f, 18.0f).forEach { x ->
                    M(x, 9.2f); L(x + 0.45f, 9.2f)
                    M(x, 12.2f); L(x + 0.45f, 12.2f)
                }
                M(8.2f, 15.2f); H(15.8f)
            }
        }
    }
}

// ---------- 绘制辅助 ----------

private const val KAPPA = 0.5522848f

private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

private fun ImageVector.Builder.stroke(
    width: Float = 1.8f,
    cap: StrokeCap = StrokeCap.Round,
    join: StrokeJoin = StrokeJoin.Round,
    block: PathBuilder.() -> Unit,
) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = cap,
        strokeLineJoin = join,
    ) { block() }
}

private fun ImageVector.Builder.fill(block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Black)) { block() }
}

private fun PathBuilder.M(x: Float, y: Float) = moveTo(x, y)
private fun PathBuilder.L(x: Float, y: Float) = lineTo(x, y)
private fun PathBuilder.H(x: Float) = horizontalLineTo(x)
private fun PathBuilder.V(y: Float) = verticalLineTo(y)
private fun PathBuilder.Z() = close()
private fun PathBuilder.C(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = curveTo(x1, y1, x2, y2, x, y)

/** 三次贝塞尔近似圆（可描边、可填充）。 */
private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx + r, cy)
    curveTo(cx + r, cy + r * KAPPA, cx + r * KAPPA, cy + r, cx, cy + r)
    curveTo(cx - r * KAPPA, cy + r, cx - r, cy + r * KAPPA, cx - r, cy)
    curveTo(cx - r, cy - r * KAPPA, cx - r * KAPPA, cy - r, cx, cy - r)
    curveTo(cx + r * KAPPA, cy - r, cx + r, cy - r * KAPPA, cx + r, cy)
    close()
}

/** 圆角矩形路径。 */
private fun PathBuilder.rrect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    val rr = r.coerceAtMost(minOf(w, h) / 2f)
    moveTo(x + rr, y)
    lineTo(x + w - rr, y)
    curveTo(x + w - rr + rr * KAPPA, y, x + w, y + rr - rr * KAPPA, x + w, y + rr)
    lineTo(x + w, y + h - rr)
    curveTo(x + w, y + h - rr + rr * KAPPA, x + w - rr + rr * KAPPA, y + h, x + w - rr, y + h)
    lineTo(x + rr, y + h)
    curveTo(x + rr - rr * KAPPA, y + h, x, y + h - rr + rr * KAPPA, x, y + h - rr)
    lineTo(x, y + rr)
    curveTo(x, y + rr - rr * KAPPA, x + rr - rr * KAPPA, y, x + rr, y)
    close()
}
