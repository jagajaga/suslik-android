/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

/**
 * Which Material Symbol stands for a Lucide icon that a bot names in a drawing: the symbol's code, its name, the icons.
 * Only the same thing counts: a name that is not here is drawn by Lucide, and then so is every icon of that drawing
 * ([ViewLook.hasIcons]). The glyphs are in the app's two symbol fonts and, where those have none, in Symbols-Views-*.ttf
 * (cut from Material Symbols Rounded, weight 500, Apache 2.0); ViewSymbolsTest checks that each is somewhere.
 */
// feature: chat.markdown
object ViewSymbols {
  /** The code, or 0. */
  fun of(lucide: String): Int = codes[lucide] ?: 0

  private val codes: Map<String, Int> by lazy {
    val map = HashMap<String, Int>()
    for (line in TABLE.lineSequence()) {
      val words = line.trim().split(' ')
      if (words.size > 2) for (k in 2 until words.size) map[words[k]] = words[0].toInt(16)
    }
    map
  }

  private const val TABLE = """
    eb3b ac_unit snowflake
    e92c accessibility_new person-standing
    e84f account_balance landmark
    e850 account_balance_wallet wallet
    f20b account_circle circle-user circle-user-round user-circle
    e97a account_tree git-fork workflow
    e145 add plus
    e990 add_circle circle-plus plus-circle
    ea79 agriculture tractor
    efd8 air wind
    e855 alarm alarm-clock
    e00d align_horizontal_left align-start-vertical
    f184 alt_route git-branch
    e0e6 alternate_email at-sign
    f803 ambulance ambulance
    f1cd anchor anchor
    ea40 apartment building-2
    e149 archive archive
    e770 area_chart chart-area area-chart
    e5c4 arrow_back arrow-left move-left
    f181 arrow_circle_down circle-arrow-down arrow-down-circle
    eaaa arrow_circle_right circle-arrow-right arrow-right-circle
    f182 arrow_circle_up circle-arrow-up arrow-up-circle
    e5db arrow_downward arrow-down move-down
    e5c8 arrow_forward arrow-right move-right
    e5d8 arrow_upward arrow-up move-up
    e862 assignment_turned_in clipboard-check
    e226 attach_file paperclip
    e227 attach_money dollar-sign
    e65f auto_awesome sparkles
    e666 auto_stories book-open-text
    f19c backpack backpack
    ea67 badge id-card
    ea53 bakery_dining croissant
    eaf6 balance scale
    e26b bar_chart chart-no-axes-column bar-chart-2
    f681 bar_chart_4_bars chart-column bar-chart-3
    ea41 bathtub bath
    e1a3 battery_charging_full battery-charging
    e1a5 battery_full battery-full battery
    efdf bed bed bed-double
    f159 bedtime moon moon-star
    ea3a biotech microscope
    f08c block ban circle-slash
    e1a7 bluetooth bluetooth
    ea0b bolt zap
    f53e book_2 book
    e8e7 bookmark bookmark
    e599 bookmark_added bookmark-check
    e3ae brush brush paintbrush
    e868 bug_report bug
    f8cd build wrench
    efe6 cable cable
    e7e9 cake cake cake-slice
    ea5f calculate calculator
    ef85 calendar_add_on calendar-plus
    ebcc calendar_month calendar-days calendar
    f0d4 call phone
    e0b6 call_split split
    ef49 campaign megaphone
    f8a2 camping tent
    e888 cancel circle-x x-circle
    ead4 candlestick_chart chart-candlestick candlestick-chart
    f1f8 carpenter hammer
    eb40 casino dices dice-5
    eab1 castle castle
    ea65 celebration party-popper
    efed chair armchair
    e0c9 chat message-square-text message-square
    e0cb chat_bubble message-circle
    e668 check check
    e9de check_box square-check square-check-big check-square
    e835 check_box_outline_blank square
    f0be check_circle circle-check circle-check-big check-circle check-circle-2
    e6b1 checklist list-checks list-todo
    f19e checkroom shirt
    e5cb chevron_left chevron-left
    e5cc chevron_right chevron-right
    eb41 child_care baby
    eaae church church
    f0ff cleaning_services brush-cleaning
    e5cd close x
    f1cf close_fullscreen minimize-2 shrink
    f15c cloud cloud
    e2bf cloud_done cloud-check
    e2c0 cloud_download cloud-download download-cloud
    e2c1 cloud_off cloud-off
    e2c3 cloud_upload cloud-upload upload-cloud
    e810 cloudy_snowing cloud-snow
    e86f code code code-xml
    efef coffee coffee
    eaf5 commit git-commit-horizontal
    e915 compare_arrows arrow-left-right arrow-right-left move-horizontal
    e94d compress fold-vertical
    e31e computer monitor
    e638 confirmation_number ticket
    ea3c construction construction pickaxe
    e0ba contacts contact contact-round
    e14d content_copy copy
    e14e content_cut scissors
    e14f content_paste clipboard
    eaac cookie cookie
    e2b6 cooking chef-hat
    e8a1 credit_card credit-card
    e3be crop crop
    ecb3 crown crown
    e799 cruelty_free rabbit
    ebc5 currency_bitcoin bitcoin
    eaf1 currency_pound pound-sterling
    eaec currency_ruble russian-ruble
    eafb currency_yen japanese-yen
    f20e database database
    e92e delete trash-2 trash
    e873 description file-text scroll-text
    e1ff device_thermostat thermometer-sun thermometer-snowflake
    ead5 diamond gem
    eff5 directions_boat ship
    eff6 directions_bus bus bus-front
    eff7 directions_car car car-front
    e875 dns server
    f08f do_not_disturb_on circle-minus minus-circle
    effd door_front door-closed
    e77c door_open door-open
    f090 download download
    e66d draft file
    e151 drafts mail-open
    e746 draw pen-tool
    f6e9 ecg_heart activity heart-pulse
    ea35 eco leaf
    f097 edit pencil pen
    e745 edit_note notebook-pen square-pen
    eacc egg egg
    f102 electrical_services plug unplug
    f1a0 elevator elevator
    ea23 emoji_events trophy
    ea24 emoji_objects lightbulb
    f8b6 error circle-alert alert-circle
    ea15 euro euro
    e56d ev_station plug-zap ev-charger
    e878 event calendar-check calendar-clock
    e615 event_busy calendar-x
    e5ce expand_less chevron-up
    e5cf expand_more chevron-down
    e686 experiment flask-round
    e87a explore compass
    e87b extension puzzle
    ebbc factory factory
    e01f fast_forward fast-forward
    e020 fast_rewind rewind
    e87e favorite heart
    ef4f filter_alt funnel filter
    e90d fingerprint fingerprint fingerprint-pattern
    eb43 fitness_center dumbbell
    f0c6 flag flag
    e3e6 flash_off zap-off
    e539 flight plane
    e904 flight_land plane-landing
    e905 flight_takeoff plane-takeoff
    e818 foggy cloud-fog
    e2c7 folder folder
    e2c8 folder_open folder-open
    f87d footprint footprints
    ea99 forest trees
    e238 format_bold bold
    e23f format_italic italic
    e242 format_list_numbered list-ordered
    e243 format_paint paint-roller
    e244 format_quote quote text-quote
    e249 format_underlined underline
    e8af forum messages-square
    e5d0 fullscreen maximize fullscreen
    e5d1 fullscreen_exit minimize
    f866 function square-function
    e24a functions sigma
    e90e gavel gavel
    e0f3 genetics dna
    f012 gpp_bad shield-x
    f014 gpp_maybe shield-alert
    e55c gps_fixed locate-fixed locate
    f09a grade star
    e1b8 graphic_eq audio-lines audio-waveform
    e9b0 grid_view layout-grid grid-2x2
    ea21 group users users-round
    ebcb handshake handshake heart-handshake
    f10b handyman toolbox
    f01f headphones headphones
    e023 hearing ear
    e8fd help circle-question-mark circle-help help-circle
    e8b3 history history
    e9b2 home house home
    e549 hotel hotel
    e88b hourglass_empty hourglass
    e9f4 hub network waypoints
    ea69 icecream ice-cream-cone ice-cream
    e3f4 image image
    e156 inbox inbox
    e88e info info
    e6d3 ink_pen pen-line
    f092 insights chart-spline
    e1a1 inventory_2 package package-2 box
    e6b8 ios_share share
    e73c key key key-round
    e312 keyboard keyboard
    eb47 kitchen refrigerator
    e564 landscape mountain mountain-snow
    ea07 language languages
    e320 laptop_mac laptop laptop-minimal
    e53b layers layers layers-2
    e02f library_books library
    f02a light lamp lamp-desk lamp-floor
    e518 light_mode sun sun-medium
    e250 link link link-2
    e16f link_off unlink unlink-2
    e896 list list
    e0ee list_alt clipboard-list
    e540 local_bar martini
    e561 local_dining utensils-crossed
    e544 local_drink cup-soda
    ef55 local_fire_department flame
    e545 local_florist flower flower-2
    e546 local_gas_station fuel
    e548 local_hospital hospital
    e54a local_laundry_service washing-machine
    f05b local_offer tag tags
    e54f local_parking circle-parking square-parking
    e552 local_pizza pizza
    e558 local_shipping truck
    e559 local_taxi car-taxi-front
    e0c7 location_off map-pin-off
    f1db location_on map-pin
    e899 lock lock lock-keyhole
    e898 lock_open lock-open unlock
    ea77 login log-in
    e9ba logout log-out
    f235 luggage luggage
    ea61 lunch_dining hamburger
    e159 mail mail
    e55b map map
    f18c mark_email_read mail-check
    f033 medication pill
    e322 memory cpu
    e5d2 menu menu
    ea19 menu_book book-open
    eb98 merge git-merge merge
    e31d mic mic
    e02b mic_off mic-off
    f204 microwave microwave
    f190 monitoring chart-column-increasing chart-no-axes-combined
    ea22 mood smile laugh
    e5d3 more_horiz ellipsis more-horizontal
    e5d4 more_vert ellipsis-vertical more-vertical
    e404 movie clapperboard film
    e405 music_note music music-2
    e55c my_location crosshair
    e406 nature tree-deciduous
    eb81 newspaper newspaper
    f1e1 north_east arrow-up-right move-up-right
    f1e2 north_west arrow-up-left move-up-left
    e7f5 notifications bell
    e7f7 notifications_active bell-ring
    e7f6 notifications_off bell-off
    e110 nutrition apple
    ec15 oil_barrel barrel
    f1ce open_in_full maximize-2 expand
    e89e open_in_new external-link
    e40a palette palette
    ea63 park tree-pine
    f172 partly_cloudy_day cloud-sun
    f174 partly_cloudy_night cloud-moon
    e034 pause pause
    e1a2 pause_circle circle-pause pause-circle
    ef63 payments banknote
    eb29 pedal_bike bike
    eb58 percent percent
    f0d3 person user user-round
    ea4d person_add user-plus user-round-plus
    f565 person_check user-check user-round-check
    ef66 person_remove user-minus user-round-minus
    f106 person_search user-search user-round-search
    e91d pets paw-print
    ead7 phishing fish-symbol
    f2da phone_iphone smartphone
    e412 photo_camera camera
    e521 piano piano
    f0da pie_chart chart-pie pie-chart
    e037 play_arrow play
    e1c4 play_circle circle-play play-circle
    f048 podcasts podcast
    e63c power power
    e8ad print printer
    e123 psychiatry sprout
    ea4a psychology brain
    e80b public globe globe-2 earth
    f10d push_pin pin
    ef6b qr_code qr-code
    f04c quiz file-question-mark file-question
    f04e radar radar
    e03e radio radio
    e837 radio_button_checked circle-dot
    e836 radio_button_unchecked circle
    f176 rainy cloud-rain
    ef6e receipt_long receipt receipt-text
    e760 recycling recycle
    e8f6 redeem gift
    e15a redo redo-2 redo
    e5d5 refresh refresh-cw rotate-cw refresh-ccw
    e15b remove minus
    e040 repeat repeat
    e042 replay rotate-ccw
    e15e reply reply
    f052 report octagon-alert alert-octagon
    e56c restaurant utensils
    eb9b rocket_launch rocket
    eacd route route
    e328 router router
    e0e5 rss_feed rss
    e502 sailing sailboat
    eb3a satellite_alt satellite satellite-dish
    e161 save save
    e2eb savings piggy-bank
    eb5f scale scale-3d
    e268 scatter_plot chart-scatter scatter-chart
    efd6 schedule clock clock-3
    e80c school graduation-cap school
    ea4b science flask-conical test-tube test-tube-diagonal
    ef7a search search
    e32a security shield-half
    e163 send send send-horizontal
    e811 sentiment_dissatisfied frown annoyed
    e812 sentiment_neutral meh
    f1ea set_meal fish
    e8b8 settings settings
    e80d share share-2
    e9e0 shield shield
    f1cc shopping_bag shopping-bag handbag
    e8cb shopping_basket shopping-basket
    e8cc shopping_cart shopping-cart
    e6e1 show_chart chart-line line-chart
    f061 shower shower-head
    e202 signal_cellular_alt signal
    e044 skip_next skip-forward
    e045 skip_previous skip-back
    f89a skull skull
    f06c smart_toy bot
    ec0f solar_power solar-panel
    e7d3 soup_kitchen soup cooking-pot
    f1e4 south_east arrow-down-right move-down-right
    f1e5 south_west arrow-down-left move-down-left
    e9e4 speed gauge circle-gauge
    f1f3 sports_bar beer
    ea28 sports_esports gamepad-2 gamepad
    e839 star_half star-half
    f805 stethoscope stethoscope
    e047 stop square-stop
    ef71 stop_circle circle-stop stop-circle
    ea12 storefront store
    e41c straighten ruler
    e257 strikethrough_s strikethrough
    e8d5 swap_vert arrow-up-down arrow-down-up move-vertical
    e628 sync_disabled refresh-cw-off
    e133 syringe syringe
    f191 table table
    e32f tablet tablet
    e9ef tag hash
    e719 target target
    eb8e terminal terminal square-terminal
    e262 text_fields type
    ea66 theater_comedy drama
    f076 thermostat thermometer
    f578 thumb_down thumbs-down
    f577 thumb_up thumbs-up
    ebdb thunderstorm cloud-lightning
    e425 timer timer
    e9f5 toggle_off toggle-left
    e9f6 toggle_on toggle-right
    e199 tornado tornado
    e570 train train-front train
    e571 tram tram-front
    e8e3 trending_down trending-down
    e8e5 trending_up trending-up
    e429 tune sliders-horizontal settings-2
    e63b tv tv
    e9f9 two_wheeler motorbike
    f1ad umbrella umbrella
    e166 undo undo-2 undo
    f09b upload upload
    e1e0 usb usb
    ef76 verified badge-check
    f013 verified_user shield-check
    e8f4 visibility eye
    e8f5 visibility_off eye-off
    e04d volume_down volume-1
    e04e volume_mute volume
    e04f volume_off volume-x
    e050 volume_up volume-2
    ea70 volunteer_activism hand-heart
    f083 warning triangle-alert alert-triangle
    e798 water_drop droplet
    fffa5 water_drops droplets
    f6d6 water_full glass-water
    e176 waves waves waves-horizontal
    e766 waving_hand hand
    e63d wc toilet
    e16b weekend sofa
    e13d weight weight
    e63e wifi wifi
    e648 wifi_off wifi-off
    f1e8 wine_bar wine
    e943 work briefcase briefcase-business
    e7af workspace_premium award medal
    e8ff zoom_in zoom-in
    e900 zoom_out zoom-out
  """
}
