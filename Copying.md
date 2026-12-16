# Copy Actions

The entire goal of EQConfigurationManager (EQCM) is to copy my character configuration files around.
This doc explains the various scenarios.

# My Characters, Computers, and Monitors
For all this to make sense, I'm going to describe my characters and which machines they are normally
on.

* Slipperi (Rogue) and Purrfectly (Shaman). This is a QHD monitor.
* Wolfypaw (Druid). This is one-half of a 49-inch ultra-widescreen, so consider it also QHD.
* Sinnder (enchanter), my main. The other half of the 49-inch ultra-widescreen, so QHD.
* Primary Cleric: Dresia with Mage Persona. QHD.
* Tricest (Ranger) and Nicest (alt cleric). Ancient laptop, probably 1080p.

# Scenarios

## A New Character
This is a semi-regular event. I create a new character. I will probably create the character and entirely log
in, then remember I get crappy UI files. So I will log the character out then use EQCM to overwrite the
configuration. I should be able to pick any character from any gaming machine and copy on top of the
config files the game just wrote. It should copy everything.

## A New Persona
This is less common than an entirely new character and probably won't happen again, but if it does, it's
nearly exactly the same as A New Character, but we'll need to distinguish between personas. That is, I
would duplicate the Druid's existing configuration against the new Mage persona, for instance.

## A Character On A Different Machine
This happens all the time, perhaps several times a week. I probably want to copy everything.

## Switching Back to Normal Machine
I might have made changes while playing on the other machine and want to copy some changes back.
This is rare.

# Different Resolutions
I'll use an example. I have two clerics: Dresia and Nicest. Nicest's primary machine is the
laptop (low resolution). But she mostly only is played for Plane of Time raids,
and then she is probably on Dresia's computer, which is a much better screen.

I will never want to copy UI elements between these two. Instead, the first time I did this,
I would have copied Dresia's hotkeys but not her UI (as it wouldn't fit). I would have done
the UI manually.

When I bring Nicest to the first Plane of Time raid, I would have copied everything from the
laptop but then overwritten just the UI elements from Dresia's configuration.

# The move Process
On the character list page, I will pick a character and either right-click or you'll provide buttons for
each of the types of move reasons above. Each button will pop up the exact same page but possibly with
different checkboxes preselected.

* Character Copying From (the one I had selected) -- Pulldown list
* Character Copying To -- Pulldown list
* Checkboxes for:
  * UI Elements
  * Hotkeys and other configuration
  * Advanced Loot Options (these are the files under userdata.LF_*)

We are always copying to the machine I'm running this from, so the Copying To list should not include host names.
So the list might have:

* Dresia (Cleric)
* Dresia (Mage)
* Nicest (Cleric)

et cetera.
