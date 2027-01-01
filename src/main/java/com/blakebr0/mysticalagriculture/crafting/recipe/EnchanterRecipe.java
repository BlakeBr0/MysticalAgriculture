package com.blakebr0.mysticalagriculture.crafting.recipe;

import com.blakebr0.mysticalagriculture.api.crafting.IEnchanterRecipe;
import com.blakebr0.mysticalagriculture.init.ModRecipeTypes;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.common.util.RecipeMatcher;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

public class EnchanterRecipe implements IEnchanterRecipe {
    public static final MapCodec<EnchanterRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(builder ->
            builder.group(
                    SizedIngredient.NESTED_CODEC
                            .listOf()
                            .fieldOf("ingredients")
                            .flatXmap(
                                    field -> {
                                        var max = 2;
                                        var ingredients = field.toArray(SizedIngredient[]::new);
                                        if (ingredients.length == 0) {
                                            return DataResult.error(() -> "No ingredients for enchanter recipe");
                                        } else {
                                            return ingredients.length > max
                                                    ? DataResult.error(() -> "Too many ingredients for enchanter recipe. The maximum is: %s".formatted(max))
                                                    : DataResult.success(Arrays.stream(ingredients).toList());
                                        }
                                    },
                                    DataResult::success
                            )
                            .forGetter(recipe -> recipe.inputs),
                    Enchantment.CODEC.fieldOf("enchantment").forGetter(recipe -> recipe.enchantment)
            ).apply(builder, EnchanterRecipe::new)
    );
    public static final StreamCodec<RegistryFriendlyByteBuf, EnchanterRecipe> STREAM_CODEC = StreamCodec.of(
            EnchanterRecipe::toNetwork, EnchanterRecipe::fromNetwork
    );
    public static final RecipeSerializer<EnchanterRecipe> SERIALIZER = new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC);

    private final List<SizedIngredient> inputs;
    private final Holder<Enchantment> enchantment;

    public EnchanterRecipe(List<SizedIngredient> inputs, Holder<Enchantment> enchantment) {
        this.inputs = inputs;
        this.enchantment = enchantment;
    }

    @Override
    public boolean matches(CraftingInput inventory, Level level) {
        if (inventory.size() < 3 || inventory.getItem(2).isEmpty())
            return false;

        if (this.inputs.size() != inventory.ingredientCount() - 1)
            return false;

        return this.findIngredientMatches(inventory, new ArrayList<>(), 1) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput inventory) {
        return this.assemble(inventory, this.getMaxResultEnchantmentLevel(inventory));
    }

    @Override
    public ItemStack assemble(CraftingInput inventory, int level) {
        if (level <= 0)
            return ItemStack.EMPTY;

        var stack = inventory.getItem(2);

        if (this.enchantment.value().canEnchant(stack)) {
            var enchantments = new ItemEnchantments.Mutable(EnchantmentHelper.getEnchantmentsForCrafting(stack));

            for (var enchantment : enchantments.keySet()) {
                if (enchantment == this.enchantment && enchantments.getLevel(enchantment) >= level)
                    return ItemStack.EMPTY;

                if (enchantment != this.enchantment && Enchantment.areCompatible(enchantment, this.enchantment))
                    return ItemStack.EMPTY;
            }

            enchantments.set(enchantment, level);

            var result = stack.copyWithCount(1);

            EnchantmentHelper.setEnchantments(result, enchantments.toImmutable());

            return result;
        }

        if (stack.is(Items.BOOK)) {
            return EnchantmentHelper.createBook(new EnchantmentInstance(this.enchantment, level));
        }

        return ItemStack.EMPTY;
    }

    @Override
    public List<SizedIngredient> getIngredients() {
        return this.inputs;
    }

    @Override
    public Holder<Enchantment> getEnchantment() {
        return this.enchantment;
    }

    @Override
    public RecipeSerializer<EnchanterRecipe> getSerializer() {
        return SERIALIZER;
    }

    @Override
    public RecipeType<IEnchanterRecipe> getType() {
        return ModRecipeTypes.ENCHANTER.get();
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput inventory, int level) {
        var remaining = NonNullList.withSize(inventory.size(), ItemStack.EMPTY);

        if (level <= 0) {
            for (var i = 0; i < inventory.size(); i++) {
                remaining.set(i, inventory.getItem(i).copy());
            }

            return remaining;
        }

        var slotIndices = new ArrayList<Integer>();
        var matches = this.findIngredientMatches(inventory, slotIndices, level);

        if (matches == null) {
            matches = this.findIngredientMatches(inventory, slotIndices, 0);
        }

        if (matches != null) {
            for (var i = 0; i < matches.length; i++) {
                var slot = slotIndices.get(i);
                var stack = inventory.getItem(slot);
                var count = (long) this.inputs.get(matches[i]).count() * level;

                if (stack.getCount() > count) {
                    remaining.set(slot, stack.copyWithCount((int) (stack.getCount() - count)));
                }
            }
        }

        if (inventory.size() > 2) {
            var stack = inventory.getItem(2);
            if (stack.getCount() > 1) {
                remaining.set(2, stack.copyWithCount(stack.getCount() - 1));
            }
        }

        return remaining;
    }

    @Override
    public int getMaxResultEnchantmentLevel(RecipeInput inventory) {
        var maxLevel = this.enchantment.value().getMaxLevel();
        if (maxLevel <= 0)
            return 0;

        var slotIndices = new ArrayList<Integer>();
        if (this.findIngredientMatches(inventory, slotIndices, 1) == null)
            return 0;

        var low = 1;
        var high = maxLevel;

        while (low < high) {
            var mid = (low + high + 1) >>> 1;

            if (this.findIngredientMatches(inventory, slotIndices, mid) != null) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }

        return low;
    }

    private int @Nullable [] findIngredientMatches(RecipeInput inventory, List<Integer> slotIndices, int level) {
        var stacks = new ArrayList<ItemStack>();
        slotIndices.clear();

        var inputSlots = Math.min(2, inventory.size());

        for (var i = 0; i < inputSlots; i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) {
                stacks.add(stack);
                slotIndices.add(i);
            }
        }

        if (stacks.size() != this.inputs.size())
            return null;

        var predicates = this.inputs.stream()
                .<Predicate<ItemStack>>map(input -> level > 0
                        ? stack -> input.ingredient().test(stack) && stack.getCount() >= (long) input.count() * level
                        : stack -> input.ingredient().test(stack))
                .toList();

        return RecipeMatcher.findMatches(stacks, predicates);
    }

    private static EnchanterRecipe fromNetwork(RegistryFriendlyByteBuf buffer) {
        var inputs = SizedIngredient.STREAM_CODEC.apply(ByteBufCodecs.list()).decode(buffer);
        var enchantment = Enchantment.STREAM_CODEC.decode(buffer);

        return new EnchanterRecipe(inputs, enchantment);
    }

    private static void toNetwork(RegistryFriendlyByteBuf buffer, EnchanterRecipe recipe) {
        SizedIngredient.STREAM_CODEC.apply(ByteBufCodecs.list()).encode(buffer, recipe.inputs);
        Enchantment.STREAM_CODEC.encode(buffer, recipe.enchantment);
    }
}
