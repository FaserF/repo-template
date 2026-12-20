import 'package:flutter/animation.dart';
import 'package:flutter/painting.dart';

/// Canonical FaserF 120+Hz Design Tokens for Flutter (synced from FaserF/repo-template).
/// Mirrors `frontend-template/shared-tokens/faserf-tokens.css`.
abstract final class FaserfColors {
  static const Color backgroundDark = Color(0xFF0A0C12);
  static const Color backgroundOled = Color(0xFF000000);
  static const Color backgroundLight = Color(0xFFF4F6FA);

  static const Color surfaceGlass = Color(0xFF141418);
  static const Color surfaceElevated = Color(0xFF1A1A20);
  static const Color surfaceLight = Color(0xFFFFFFFF);

  static const Color accentCyan = Color(0xFF03A9F4);
  static const Color accentEmerald = Color(0xFF10B981);
  static const Color accentIndigo = Color(0xFF6366F1);
  static const Color accentAmber = Color(0xFFF59E0B);
  static const Color accentCoral = Color(0xFFFF4F7B);
  static const Color accentBlue = Color(0xFF3B82F6);
  static const Color accentTeal = Color(0xFF14B8A6);

  static const Color glassFillDark = Color(0x8F1E222D);
  static const Color glassFillOled = Color(0x0EFFFFFF);
  static const Color glassFillLight = Color(0xADFFFFFF);

  static const Color glassBorderDark = Color(0x1FFFFFFF);
  static const Color glassBorderLight = Color(0xB8FFFFFF);
  static const Color separatorDark = Color(0x1CFFFFFF);
  static const Color separatorLight = Color(0x14000000);
}

abstract final class FaserfMotion {
  static const Cubic springCurve = Cubic(0.22, 1.0, 0.36, 1.0);
  static const Cubic springSlowCurve = Cubic(0.19, 1.0, 0.22, 1.0);
  static const Cubic nonLinearSpinCurve = Cubic(0.8, 0.0, 0.2, 1.0);
  static const Cubic nonLinearPulseCurve = Cubic(0.25, 0.8, 0.25, 1.0);

  static const Duration fast = Duration(milliseconds: 180);
  static const Duration tabEnter = Duration(milliseconds: 240);
  static const Duration scaleIn = Duration(milliseconds: 280);
  static const Duration slow = Duration(milliseconds: 320);
  static const Duration shake = Duration(milliseconds: 400);
  static const Duration shimmer = Duration(milliseconds: 1350);
  static const Duration nonLinearSpin = Duration(milliseconds: 1400);
  static const Duration nonLinearPulse = Duration(milliseconds: 1800);
}

abstract final class FaserfGlass {
  static const double blurSigma = 28.0;
  static const double cardRadius = 22.0;
  static const double cardRadiusFlat = 18.0;
  static const double inputRadius = 16.0;
}

abstract final class FaserfPerf {
  static const double reducedMotionBlurSigma = 0.0;
  static const Duration lowPerfCooldownOn = Duration(seconds: 15);
  static const Duration lowPerfCooldownOff = Duration(minutes: 3);
}
