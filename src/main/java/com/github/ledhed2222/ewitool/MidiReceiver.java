/**
 * This file is part of EWItool.
 *
 *  EWItool is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  EWItool is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with EWItool.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.github.ledhed2222.ewitool;

import javax.sound.midi.MidiMessage;
import javax.sound.midi.Receiver;
import javax.sound.midi.SysexMessage;

import com.github.ledhed2222.ewitool.SendMsg.MidiMsgType;
import javafx.application.Platform;

public class MidiReceiver implements Receiver {

  SharedData sharedData;
  MidiMonitorMessage mmsg;

  /**
   * @param pSharedData
   */
  public MidiReceiver( SharedData pSharedData ) {
    sharedData = pSharedData;
    mmsg = new MidiMonitorMessage();
    mmsg.direction = MidiMonitorMessage.MidiDirection.RECEIVED;
  }

  @Override
  public synchronized void send( MidiMessage message, long timeStamp ) {

    // we are currently only interested in SysEx messages from the EWI
    // Unfortunately the structure of the SysEx messages is not consistent - we
    // have to examine the first few bytes...

    if (message instanceof SysexMessage) {
      byte[] messageBytes = ((SysexMessage) message).getData();
      System.out.println("DEBUG: SysEx message received, length=" + messageBytes.length +
                         ", first bytes: 0x" + String.format("%02X %02X %02X %02X",
                         messageBytes[0] & 0xFF, messageBytes[1] & 0xFF,
                         messageBytes[2] & 0xFF, messageBytes[3] & 0xFF));
      
      if (sharedData.getMidiMonitoring()) {
        mmsg.type = MidiMsgType.SYSEX;
        mmsg.bytes = ((SysexMessage) message).getData();
        sharedData.monitorQ.add( mmsg );
      }

      if (messageBytes[0] == MidiHandler.MIDI_SYSEX_AKAI_ID &&
          messageBytes[1] == MidiHandler.MIDI_SYSEX_AKAI_EWI4K /* &&
	        messageBytes[2] == MidiHandler.MIDI_SYSEX_ALLCHANNELS */
         ) { // PATCH or QuickPC

        System.out.println("DEBUG: AKAI EWI message received, type byte: 0x" + String.format("%02X", messageBytes[3] & 0xFF));

        if (messageBytes[3] == MidiHandler.MIDI_PRESET_DUMP) {
          if (messageBytes.length != (MidiHandler.EWI_SYSEX_PRESET_DUMP_LEN - 1)) {
            System.err.println( "Error - Invalid preset dump SysEx received from EWI (" + messageBytes.length + " bytes)" );
            return;
          }
          // PATCH...
          EWI4000sPatch thisPatch = new EWI4000sPatch();
          thisPatch.patchBlob[0] = (byte) 0b11110000; // 0xf0
          for (int b = 0; b < (MidiHandler.EWI_SYSEX_PRESET_DUMP_LEN - 1); b++) thisPatch.patchBlob[b+1] = messageBytes[b];
          thisPatch.patchBlob[MidiHandler.EWI_SYSEX_PRESET_DUMP_LEN - 1] = (byte) 0b11110111; // 0xf7
          thisPatch.decodeBlob();
          System.out.println("DEBUG: Patch dump received, header[3] = 0x" + String.format("%02X", thisPatch.header[3] & 0xFF) +
                             ", internalPatchNum = " + thisPatch.internalPatchNum);
          if (thisPatch.header[3] == MidiHandler.MIDI_SYSEX_ALLCHANNELS) {
            int thisPatchNum = thisPatch.internalPatchNum;   
            if (thisPatchNum < 0 || thisPatchNum >= EWI4000sPatch.EWI_NUM_PATCHES) {
              System.err.println( "Error - Invalid patch number (" + thisPatchNum + ") received from EWI");
            } else {
              // adjust thisPatchNum to be displayed version of the patch number
              if (thisPatchNum == 99)
                thisPatchNum = 0;
              else
                thisPatchNum++;
              sharedData.ewiPatchList[thisPatchNum] = thisPatch ;
              if (thisPatchNum == 99) sharedData.setLastPatchLoaded( thisPatchNum );
              sharedData.patchQ.add( thisPatchNum );
              Debugger.log( "DEBUG - MidiReceiver: Patch number: " + thisPatchNum + " received" );
              System.out.println("✓ Received patch " + (thisPatchNum + 1) + " from EWI");
            }
          } else {
            System.err.println("DEBUG: Patch dump ignored - header[3] is 0x" +
                               String.format("%02X", thisPatch.header[3] & 0xFF) +
                               " (expected 0x7F for ALL CHANNELS)");
          }
          return;
        }

        if (messageBytes[3] == MidiHandler.MIDI_QUICKPC_DUMP) {
          if (messageBytes.length != (MidiHandler.EWI_SYSEX_QUICKPC_DUMP_LEN - 1)) {
            System.err.println( "Error - Invalid preset QuickPC dump SysEx received from EWI (" + messageBytes.length + " bytes)" );
            return;
          }
          // QUICKPC...
          for (int qpc = 0; qpc < MidiHandler.EWI_NUM_QUICKPCS; qpc++) 
            sharedData.quickPCs[qpc] = messageBytes[qpc + 5];
          sharedData.loadedQuickPCs = true;
          Debugger.log( "DEBUG - MidiReceiver: " + sharedData.quickPCs.length + " Quick PCs received" );
          return;
        }
      }

      if (messageBytes[0] == MidiHandler.MIDI_SYSEX_NONREALTIME &&
          (messageBytes[1] & 0xFF) <= 0x7F) { // DEVICE ID (accept any valid device ID 0x00-0x7F)
        if (messageBytes.length != (MidiHandler.EWI_SYSEX_ID_RESPONSE_LEN - 1)) {
          sharedData.deviceIdQ.add( SharedData.DeviceIdResponse.WRONG_LENGTH );
          return;
        }
        if (messageBytes[4] != MidiHandler.MIDI_SYSEX_AKAI_ID) {
          sharedData.deviceIdQ.add( SharedData.DeviceIdResponse.NOT_AKAI );
          return;
        }
        if (messageBytes[5] != MidiHandler.MIDI_SYSEX_AKAI_EWI4K) {
          sharedData.deviceIdQ.add( SharedData.DeviceIdResponse.NOT_EWI4000S );
          return;
        }
        // Could get firmware version here too if needed...
        int deviceId = messageBytes[1] & 0xFF;
        Debugger.log( "DEBUG - MidiReceiver got correct EWI4000s Device ID response (Device ID: 0x" +
                     String.format("%02X", deviceId) + ")" );
        sharedData.deviceIdQ.add( SharedData.DeviceIdResponse.IS_EWI4000S);
        // must use runLater as not on GUI thread here...
        Platform.runLater( () -> {
          sharedData.setEwiAttached( true );
        } );
        return;
      }

      // Format message bytes as hex for easier debugging
      StringBuilder hexDump = new StringBuilder();
      int dumpLength = Math.min(messageBytes.length, 16); // Show first 16 bytes
      for (int i = 0; i < dumpLength; i++) {
        hexDump.append(String.format("0x%02X ", messageBytes[i] & 0xFF));
      }
      if (messageBytes.length > 16) {
        hexDump.append("...");
      }
      System.err.println( "Warning - Unrecognised SysEx type of length " + messageBytes.length +
                          " received from EWI: " + hexDump.toString().trim() );
    }
  }

  @Override
  public void close() {

  }

}
