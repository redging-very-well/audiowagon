/*
SPDX-FileCopyrightText: 2021 MoleMan1024 <moleman1024dev@gmail.com>
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.player.data

import en.redgwell.audiowagon.enums.CustomAction

data class CustomActionEvent(val action: CustomAction) {
    var syncURL: String = ""
}
