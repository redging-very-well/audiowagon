/*
SPDX-FileCopyrightText: 2021 MoleMan1024 <moleman1024dev@gmail.com>
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon

import en.redgwell.audiowagon.enums.SettingKey

data class SettingChangeEvent(val key: SettingKey, val value: Any? = null)
