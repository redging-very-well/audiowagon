package en.redgwell.audiowagon.filestorage.usb.lowlevel.filesystem.fat32

import en.redgwell.audiowagon.filestorage.usb.lowlevel.driver.BlockDeviceDriver
import en.redgwell.audiowagon.filestorage.usb.lowlevel.filesystem.FileSystem
import en.redgwell.audiowagon.filestorage.usb.lowlevel.filesystem.FileSystemCreator
import en.redgwell.audiowagon.filestorage.usb.lowlevel.partition.PartitionTableEntry

/**
 * Created by magnusja on 28/02/17.
 */

class Fat32FileSystemCreator : FileSystemCreator {

    override fun read(entry: PartitionTableEntry, blockDevice: BlockDeviceDriver): FileSystem? {
        return Fat32FileSystem.read(blockDevice)
    }
}
