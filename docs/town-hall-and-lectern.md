# Town Hall and law lectern

Both are ordinary blocks that an admin points Civics at. Build them where players gather, for example a spawn building.

## Town Hall

Right-clicking the Town Hall block opens the Civics main menu, the same menu as `/civics`. On Bedrock, tapping or using the block does the same.

The block does nothing else while it is the Town Hall: a chest does not open and a bell does not ring. Choose something decorative, such as a bell or a lodestone.

**Set it:**

1. Stand within 5 blocks of the block and look at it.
2. Run `/civics admin set townhall`, or choose **Admin → Set Town Hall**.
3. The chat confirms the position, and the change goes into the public record (`/civics records admin`).

There is one Town Hall. Setting it again moves it. Breaking the block does no harm: right-clicks simply stop opening the menu until it is set again.

## Law lectern

The law lectern holds a written book, "Laws of the land":

- page 1 lists every law that is pending or in force;
- each law then starts on its own page.

Civics checks the lectern every second and rewrites the book when:

- a law is enacted or repealed;
- a pending law comes into force;
- the lectern is moved;
- the lectern stands empty (for example after it was broken and placed again).

Anyone can read the book.

**The book never leaves a lectern.** Every copy Civics writes is marked, and:

- nobody can take it;
- players cannot put their own book on the law lectern;
- breaking, blowing up or burning a lectern takes the book off first, so only the lectern itself drops;
- a marked book is removed from block drops, and is never allowed to appear as an item in the world, whatever the path.

Breaking and replacing the lectern therefore gives a fresh book on the lectern, and no extra book anywhere else.

**Set it:**

1. Place a lectern. Leave it empty; Civics puts the book in.
2. Stand within 5 blocks, look at the lectern, and run `/civics admin set lectern` (or **Admin → Set law lectern**).
   If the block you look at is not a lectern, the answer is "Look at a lectern first."
3. Within a second the book appears on the lectern.

**Moving it:** set the law lectern again at the new spot. The old lectern is emptied:

- at once, if its chunk is loaded;
- otherwise as soon as its chunk loads again, also after a restart.

**If the lectern is broken or replaced:**

- Civics logs one warning in the console, naming the position. It does not repeat the warning every second.
- It skips the spot until a lectern stands there again; then it writes the book.
- To use another spot, set the lectern again.
- A lectern in an unloaded chunk is skipped quietly and filled when the chunk loads.

The same law book is in the menu (**Law book**) and in the commands `/civics laws` and `/civics law <number>`:

- Java players read it as a book;
- Bedrock players read it as a form.
