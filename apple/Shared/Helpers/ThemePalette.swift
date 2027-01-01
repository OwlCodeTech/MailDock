import Foundation
import SwiftUI

public enum AccentPreset: String, CaseIterable, Identifiable, Hashable {
    case graphite
    case ocean
    case sage
    case amber
    case terracotta
    case indigo
    case plum
    case slate

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .graphite: return "石墨墨岩"
        case .ocean: return "海湾蓝"
        case .sage: return "鼠尾草绿"
        case .amber: return "琥珀茶"
        case .terracotta: return "陶土赤"
        case .indigo: return "靛青"
        case .plum: return "烟梅"
        case .slate: return "雾蓝灰"
        }
    }

    public var lightHex: String {
        switch self {
        case .graphite: return "#3f444d"
        case .ocean: return "#225cc7"
        case .sage: return "#2e6f5b"
        case .amber: return "#a16207"
        case .terracotta: return "#b84a39"
        case .indigo: return "#4448a8"
        case .plum: return "#7d4a6d"
        case .slate: return "#4a657c"
        }
    }

    public var darkHex: String {
        switch self {
        case .graphite: return "#c8cdd6"
        case .ocean: return "#6998f2"
        case .sage: return "#5bb397"
        case .amber: return "#dfa248"
        case .terracotta: return "#e07b6b"
        case .indigo: return "#878be8"
        case .plum: return "#c286b0"
        case .slate: return "#82a3bf"
        }
    }

    public func swatchColor(isDark: Bool) -> Color {
        Color(mailDockHex: isDark ? darkHex : lightHex)
    }
}

public let defaultAccentColorId = AccentPreset.graphite.rawValue

public func isValidHexColor(_ raw: String) -> Bool {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard trimmed.count == 7, trimmed.first == "#" else { return false }
    for scalar in trimmed.dropFirst().unicodeScalars {
        let isDigit = scalar.value >= 48 && scalar.value <= 57
        let isLower = scalar.value >= 97 && scalar.value <= 102
        let isUpper = scalar.value >= 65 && scalar.value <= 70
        if !(isDigit || isLower || isUpper) {
            return false
        }
    }
    return true
}

public func normalizeAccentColor(_ raw: String?) -> String {
    let trimmed = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    if trimmed.isEmpty {
        return defaultAccentColorId
    }
    if let preset = AccentPreset(rawValue: trimmed) {
        return preset.rawValue
    }
    if isValidHexColor(trimmed) {
        return trimmed
    }
    return defaultAccentColorId
}

public func resolveAccentHex(_ accentColor: String, isDark: Bool) -> String {
    let normalized = normalizeAccentColor(accentColor)
    if let preset = AccentPreset(rawValue: normalized) {
        return isDark ? preset.darkHex : preset.lightHex
    }
    return normalized
}

public func accentDisplayLabel(_ accentColor: String) -> String {
    let normalized = normalizeAccentColor(accentColor)
    if let preset = AccentPreset(rawValue: normalized) {
        return preset.label
    }
    return "自定义 \(normalized.uppercased())"
}

public func preferredColorScheme(for theme: FfiThemeMode?) -> ColorScheme? {
    switch theme ?? .system {
    case .system: return nil
    case .light: return .light
    case .dark: return .dark
    }
}

public struct MailDockThemePalette {
    public let accentHex: String
    public let accent: Color
    public let accentSoft: Color
    public let accentBorder: Color
    public let onAccent: Color
    public let canvasBackground: Color
    public let cardSurface: Color
    public let subtleBorder: Color
    public let isDark: Bool

    public init(accentColor: String?, colorScheme: ColorScheme) {
        let isDark = colorScheme == .dark
        self.isDark = isDark
        let normalized = normalizeAccentColor(accentColor)
        let resolvedHex = resolveAccentHex(normalized, isDark: isDark)
        let rgb = Self.parseRgb(resolvedHex)
        let adjustedRgb = Self.adjustForLegibility(
            rgb: rgb,
            isDark: isDark,
            isCustom: AccentPreset(rawValue: normalized) == nil
        )
        let accentColorValue = Color(
            red: adjustedRgb.r,
            green: adjustedRgb.g,
            blue: adjustedRgb.b
        )
        let isGraphite = normalized == AccentPreset.graphite.rawValue

        self.accentHex = resolvedHex
        self.accent = accentColorValue
        self.accentSoft = accentColorValue.opacity(
            isDark ? (isGraphite ? 0.16 : 0.18) : (isGraphite ? 0.09 : 0.11)
        )
        self.accentBorder = accentColorValue.opacity(
            isDark ? (isGraphite ? 0.28 : 0.36) : (isGraphite ? 0.22 : 0.28)
        )
        self.onAccent = Self.relativeLuminance(adjustedRgb) > 0.42
            ? Color(mailDockHex: "#121316")
            : .white
        self.canvasBackground = isDark
            ? Color(mailDockHex: "#0F1115")
            : Color(mailDockHex: "#F7F6F3")
        self.cardSurface = isDark
            ? Color(mailDockHex: "#171A20")
            : Color(mailDockHex: "#FFFFFF")
        self.subtleBorder = isDark
            ? Color(mailDockHex: "#262B35")
            : Color(mailDockHex: "#E7E4DC")
    }

    private static func parseRgb(_ hex: String) -> (r: Double, g: Double, b: Double) {
        let cleaned = hex.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "#", with: "")
        guard cleaned.count == 6, let value = UInt32(cleaned, radix: 16) else {
            return (0.247, 0.267, 0.302)
        }
        return (
            r: Double((value >> 16) & 0xFF) / 255.0,
            g: Double((value >> 8) & 0xFF) / 255.0,
            b: Double(value & 0xFF) / 255.0
        )
    }

    private static func relativeLuminance(_ rgb: (r: Double, g: Double, b: Double)) -> Double {
        func linear(_ c: Double) -> Double {
            c <= 0.03928 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(rgb.r) + 0.7152 * linear(rgb.g) + 0.0722 * linear(rgb.b)
    }

    private static func adjustForLegibility(
        rgb: (r: Double, g: Double, b: Double),
        isDark: Bool,
        isCustom: Bool
    ) -> (r: Double, g: Double, b: Double) {
        guard isCustom else { return rgb }
        let lum = relativeLuminance(rgb)
        if isDark && lum < 0.20 {
            let factor = 0.42
            return (
                r: min(1.0, rgb.r + (1.0 - rgb.r) * factor),
                g: min(1.0, rgb.g + (1.0 - rgb.g) * factor),
                b: min(1.0, rgb.b + (1.0 - rgb.b) * factor)
            )
        }
        if !isDark && lum > 0.72 {
            let factor = 0.65
            return (r: rgb.r * factor, g: rgb.g * factor, b: rgb.b * factor)
        }
        return rgb
    }
}

extension Color {
    public init(mailDockHex hex: String, fallback: Color = Color(red: 0.247, green: 0.267, blue: 0.302)) {
        let cleaned = hex.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "#", with: "")
        guard let value = UInt64(cleaned, radix: 16) else {
            self = fallback
            return
        }
        switch cleaned.count {
        case 6:
            self.init(
                red: Double((value >> 16) & 0xFF) / 255.0,
                green: Double((value >> 8) & 0xFF) / 255.0,
                blue: Double(value & 0xFF) / 255.0
            )
        case 8:
            self.init(
                red: Double((value >> 16) & 0xFF) / 255.0,
                green: Double((value >> 8) & 0xFF) / 255.0,
                blue: Double(value & 0xFF) / 255.0,
                opacity: Double((value >> 24) & 0xFF) / 255.0
            )
        default:
            self = fallback
        }
    }
}

/// Calm adaptive Liquid Glass surface modifier using `.ultraThinMaterial` and hairline specular edges.
public struct MailDockGlassModifier: ViewModifier {
    @Environment(\.colorScheme) private var colorScheme
    private let cornerRadius: CGFloat
    private let tint: Color?

    public init(cornerRadius: CGFloat = 14, tint: Color? = nil) {
        self.cornerRadius = cornerRadius
        self.tint = tint
    }

    public func body(content: Content) -> some View {
        let isDark = colorScheme == .dark
        content
            .background {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(.ultraThinMaterial)
                    .overlay {
                        if let tint {
                            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                                .fill(tint.opacity(isDark ? 0.08 : 0.05))
                        }
                    }
            }
            .overlay {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .strokeBorder(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(isDark ? 0.20 : 0.75),
                                Color.primary.opacity(isDark ? 0.06 : 0.08),
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 0.75
                    )
            }
            .shadow(
                color: Color.black.opacity(isDark ? 0.28 : 0.06),
                radius: isDark ? 10 : 8,
                x: 0,
                y: 3
            )
    }
}

extension View {
    public func mailDockGlass(cornerRadius: CGFloat = 14, tint: Color? = nil) -> some View {
        modifier(MailDockGlassModifier(cornerRadius: cornerRadius, tint: tint))
    }
}
