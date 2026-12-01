package com.roaderagent.app;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression guard for avatar selection: the four bundled animations are grouped under
 * "内置动态头像", so a prefix check for "内置" would bind the default pixel avatar instead of
 * the selected animation.
 */
class AvatarChoiceTest
{
    @Test
    void onlyTheExactPixelLabelSelectsTheDefaultAvatar()
    {
        assertTrue(SettingsWindow.isBuiltinPixelAvatarLabel("内置像素头像（默认）"));
        assertFalse(SettingsWindow.isBuiltinPixelAvatarLabel(
                "内置动态头像 / 阿米娅（生日） · idle-floating-blink"));
        assertFalse(SettingsWindow.isBuiltinPixelAvatarLabel(
                "内置动态头像 / 凯尔希 · idle-floating-blink"));
        assertFalse(SettingsWindow.isBuiltinPixelAvatarLabel("v2.8 图集 / ray · idle-floating-blink"));
    }
}
