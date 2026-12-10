package com.engineeringwithspringboot.vectordatabases.catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * A generated shop catalogue: 24 kinds of product x 10 brands x 10 colours x 2 phrasings = 4,800 items. Deterministic,
 * so every database holds the same items with the same ids. Item ids run kind by kind (1-200 are cat beds), the way a
 * catalogue loaded one supplier feed at a time would be.
 */
public final class Catalog {

    public record Item(int id, String kind, String code, String name, String description) {

        /** What gets embedded: everything a shopper could see on the product page. */
        public String text() {
            return name + " " + code + ". " + description;
        }
    }

    public static final List<String> BRANDS =
            List.of("Acorn", "Brightwell", "Corvid", "Dunmore", "Elara", "Fenwick", "Galloway", "Harrow", "Ingle", "Juniper");
    public static final List<String> COLOURS =
            List.of("red", "blue", "green", "black", "white", "grey", "yellow", "orange", "purple", "brown");

    public static final List<Kind> KINDS = List.of(
            new Kind("cat bed", List.of("cat bed", "plush cat cushion"),
                    List.of("Soft fleece lining for cats.", "Raised rim cats love to lean on.", "Machine-washable cover for cat owners."),
                    "somewhere cozy for my kitten to nap"),
            new Kind("dog leash", List.of("dog leash", "reflective dog lead"),
                    List.of("Padded handle for strong dogs.", "Clip fits any dog collar.", "Two metres long for daily dog walks."),
                    "something to hold my puppy on walkies"),
            new Kind("running shoes", List.of("running shoes", "road running trainers"),
                    List.of("Cushioned sole for long runs.", "Breathable mesh upper for runners.", "Light enough for race day running."),
                    "sneakers for jogging"),
            new Kind("hiking boots", List.of("hiking boots", "waterproof walking boots"),
                    List.of("Grippy outsole for rocky hikes.", "Ankle support on steep hiking trails.", "Waterproof leather boots for hikers."),
                    "footwear for mountain treks"),
            new Kind("sofa", List.of("sofa", "three-seat sofa"),
                    List.of("Deep cushions for lounging on the sofa.", "Stain-resistant fabric upholstery.", "Solid wood sofa frame."),
                    "a comfy couch"),
            new Kind("office chair", List.of("office chair", "ergonomic desk chair"),
                    List.of("Adjustable lumbar support for the office.", "Mesh back keeps you cool at your desk.", "Five-wheel base and height lever."),
                    "a seat for working at my computer all day"),
            new Kind("laptop", List.of("laptop", "notebook computer"),
                    List.of("14-inch screen and a full-day battery.", "16 GB memory for multitasking.", "Backlit keyboard for working late."),
                    "a portable PC for programming"),
            new Kind("headphones", List.of("headphones", "over-ear headphones"),
                    List.of("Active noise cancelling for travel.", "Thirty hours of wireless playback.", "Soft ear cushions for long sessions."),
                    "cans to listen to music on the train"),
            new Kind("coffee maker", List.of("coffee maker", "drip coffee machine"),
                    List.of("Brews twelve cups of coffee.", "Keeps the coffee pot warm for two hours.", "Programmable timer for fresh coffee."),
                    "an appliance to brew my morning espresso"),
            new Kind("blender", List.of("blender", "countertop blender"),
                    List.of("Crushes ice in seconds.", "1,200-watt motor and glass jug.", "Pulse setting for soups and sauces."),
                    "a gadget for making smoothies"),
            new Kind("tent", List.of("camping tent", "two-person tent"),
                    List.of("Sets up in five minutes at the campsite.", "Waterproof flysheet for camping in storms.", "Mesh door keeps insects out of the tent."),
                    "shelter for sleeping outdoors"),
            new Kind("backpack", List.of("backpack", "daypack"),
                    List.of("Padded laptop sleeve inside the pack.", "Water bottle side pockets.", "Twenty-litre backpack for daily use."),
                    "a rucksack for carrying school books"),
            new Kind("bike helmet", List.of("bike helmet", "cycling helmet"),
                    List.of("Vents keep cyclists cool.", "Adjustable dial fit for every rider.", "Rear light clips onto the helmet."),
                    "head protection for my commute on two wheels"),
            new Kind("yoga mat", List.of("yoga mat", "non-slip exercise mat"),
                    List.of("Six millimetres thick for yoga practice.", "Carry strap for the studio.", "Textured surface for sweaty yoga sessions."),
                    "a pad for stretching and pilates"),
            new Kind("umbrella", List.of("umbrella", "folding umbrella"),
                    List.of("Wind-resistant ribs for stormy days.", "Opens with one button.", "Fits in a coat pocket when folded."),
                    "something to keep me dry in a downpour"),
            new Kind("wristwatch", List.of("wristwatch", "analogue watch"),
                    List.of("Sapphire crystal watch face.", "Water-resistant to 50 metres.", "Leather watch strap."),
                    "a timepiece to wear every day"),
            new Kind("sunglasses", List.of("sunglasses", "polarised sunglasses"),
                    List.of("Full UV400 protection lenses.", "Lightweight frames for summer.", "Scratch-resistant lenses with a case."),
                    "shades that cut glare at the beach"),
            new Kind("frying pan", List.of("frying pan", "non-stick frying pan"),
                    List.of("Even heating on gas and induction hobs.", "Oven-safe frying pan handle.", "Twenty-eight centimetres wide."),
                    "a skillet for cooking eggs"),
            new Kind("kettle", List.of("electric kettle", "cordless kettle"),
                    List.of("Boils 1.7 litres in three minutes.", "Auto shut-off when boiled.", "Limescale filter in the spout."),
                    "a way to heat water for tea quickly"),
            new Kind("desk lamp", List.of("desk lamp", "LED desk lamp"),
                    List.of("Three colour temperatures for the desk.", "Flexible neck and dimmer.", "USB port in the lamp base."),
                    "a light for reading late at night"),
            new Kind("guitar", List.of("acoustic guitar", "steel-string guitar"),
                    List.of("Spruce top with a warm tone.", "Comes with a gig bag and picks.", "Full-size guitar body."),
                    "a six-string instrument for a beginner"),
            new Kind("phone case", List.of("phone case", "shockproof phone case"),
                    List.of("Raised edges protect the screen.", "Slim fit for wireless charging.", "Drop-tested from two metres."),
                    "a protective cover for my smartphone"),
            new Kind("toothbrush", List.of("electric toothbrush", "sonic toothbrush"),
                    List.of("Two-minute timer with quadrant pacer.", "Three brushing modes.", "Charges in a travel case."),
                    "a dental cleaning gadget"),
            new Kind("plant pot", List.of("plant pot", "ceramic plant pot"),
                    List.of("Drainage hole and saucer.", "Glazed finish for indoor plants.", "Fits a fifteen-centimetre plant."),
                    "a planter for my succulents"));

    public static final int PER_KIND = BRANDS.size() * COLOURS.size() * 2;

    private Catalog() {
    }

    public static List<Item> items() {
        var items = new ArrayList<Item>();
        int id = 0;
        for (var kind : KINDS) {
            for (var brand : BRANDS) {
                for (var colour : COLOURS) {
                    for (var noun : kind.nouns()) {
                        id++;
                        var feature = kind.features().get(id % kind.features().size());
                        items.add(new Item(id, kind.name(), code(id, brand),
                                brand + " " + colour + " " + noun, "A " + colour + " " + noun + " by " + brand + ". " + feature));
                    }
                }
            }
        }
        return items;
    }

    /** A model number: the brand's initial and a letter, then four digits; unique per item (7,919 is prime). */
    static String code(int id, String brand) {
        char second = (char) ('A' + (id * 31) % 26);
        return "%c%c-%04d".formatted(brand.charAt(0), second, 1000 + (id * 7919) % 9000);
    }

    public static Kind kind(String name) {
        return KINDS.stream().filter(k -> k.name().equals(name)).findFirst().orElseThrow();
    }
}
